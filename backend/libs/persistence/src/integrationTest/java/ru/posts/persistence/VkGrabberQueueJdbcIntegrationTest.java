package ru.posts.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

@SpringBootTest(classes = PersistenceIntegrationTestApp.class)
@Testcontainers
class VkGrabberQueueJdbcIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Autowired
    private VkGrabberQueueJdbc queueJdbc;

    @Autowired
    private VkAccountIncidentJdbc incidentJdbc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void modeIsOffByDefaultWithSensibleDefaults() {
        Seed seed = seedAccount(false, 400, "Europe/Samara");
        var settings = queueJdbc.loadAccountSettings(seed.accountId()).orElseThrow();
        assertThat(settings.enabled()).isFalse();
        assertThat(settings.dailyLimit()).isEqualTo(400);
        assertThat(settings.timezone()).isEqualTo("Europe/Samara");

        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        PubRef pub = seedPublication(seed, "grabber", now);

        var reserved = queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(pub.id(), pub.runAt(), now)),
                Duration.ofHours(24),
                now,
                new Random(1L));
        assertThat(reserved.modeEnabled()).isFalse();
        assertThat(reserved.planned()).isEmpty();

        var permit = queueJdbc.tryAcquireSendPermit(
                seed.accountId(), pub.id(), pub.runAt(), 0L, "pod-1", Duration.ofMinutes(3), now, new Random(1L));
        assertThat(permit.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.BYPASS_MODE_OFF);
    }

    @Test
    void thirtyDeliveriesReservedWith180To300GapsAndIdempotentDoubleReserve() {
        Seed seed = seedAccount(true, 400, "Europe/Samara");
        Instant base = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        List<VkGrabberQueueJdbc.DeliveryRef> refs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            PubRef pub = seedPublication(seed, "grabber", base);
            refs.add(new VkGrabberQueueJdbc.DeliveryRef(pub.id(), pub.runAt(), base));
        }

        var first = queueJdbc.reserveBatch(seed.accountId(), refs, Duration.ofHours(24), base, new Random(42L));
        assertThat(first.modeEnabled()).isTrue();
        assertThat(first.planned()).hasSize(30);
        for (int i = 1; i < first.planned().size(); i++) {
            long gap = Duration.between(
                            first.planned().get(i - 1).slotAt(),
                            first.planned().get(i).slotAt())
                    .toSeconds();
            assertThat(gap).isBetween(180L, 300L);
        }

        // publications.run_at must never be rewritten
        for (VkGrabberQueueJdbc.DeliveryRef ref : refs) {
            Instant storedRunAt = jdbcTemplate
                    .queryForObject(
                            "SELECT run_at FROM publications WHERE id = ?", Timestamp.class, ref.publicationId())
                    .toInstant();
            assertThat(storedRunAt).isEqualTo(ref.publicationRunAt());
        }

        // Double-click / duplicate reserve creates 0 extra reservations.
        var second = queueJdbc.reserveBatch(seed.accountId(), refs, Duration.ofHours(24), base, new Random(42L));
        assertThat(second.planned()).isEmpty();
        Integer totalRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM vk_grabber_slot_reservations WHERE social_account_id = ?",
                Integer.class,
                seed.accountId());
        assertThat(totalRows).isEqualTo(30);
    }

    @Test
    void slidingCapWithLimit5Defers6thUntilWindowExpiresAndSurvivesTimezoneAndReconnect() {
        Seed seed = seedAccount(true, 5, "Europe/Samara");
        Instant t0 = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

        Instant cursor = t0;
        Instant previousSentAt = null;
        for (int i = 0; i < 5; i++) {
            PubRef pub = seedPublication(seed, "grabber", t0);
            long version = jdbcTemplate.queryForObject(
                    "SELECT safe_queue_version FROM publications WHERE id = ?", Long.class, pub.id());
            var permit = queueJdbc.tryAcquireSendPermit(
                    seed.accountId(),
                    pub.id(),
                    pub.runAt(),
                    version,
                    "pod-1",
                    Duration.ofMinutes(3),
                    cursor,
                    new Random(i));
            // Unreserved deliveries are planned with the random 180-300 s gap. A probe 200 s after
            // the previous send may therefore be deferred until that planned slot. The old
            // expectation that any unreserved delivery is granted as soon as 180 s have passed
            // was the bug fixed for review item 2.
            if (permit.outcome() == VkGrabberQueueJdbc.PermitOutcome.DEFER) {
                assertThat(previousSentAt).isNotNull();
                assertThat(permit.deferUntil()).isAfter(cursor);
                long plannedGap =
                        Duration.between(previousSentAt, permit.deferUntil()).toSeconds();
                assertThat(plannedGap).isBetween(180L, 300L);
                cursor = permit.deferUntil();
                version = jdbcTemplate.queryForObject(
                        "SELECT safe_queue_version FROM publications WHERE id = ?", Long.class, pub.id());
                permit = queueJdbc.tryAcquireSendPermit(
                        seed.accountId(),
                        pub.id(),
                        pub.runAt(),
                        version,
                        "pod-1",
                        Duration.ofMinutes(3),
                        cursor,
                        new Random(i));
            }
            assertThat(permit.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
            queueJdbc.recordSendSuccess(permit.reservationId(), "-1_" + i, cursor);
            previousSentAt = cursor;
            cursor = cursor.plusSeconds(200);
        }

        // Simulate timezone change + token reconnect (token_version bump)
        queueJdbc.updateAccountSettings(seed.accountId(), true, 5, "Asia/Vladivostok");
        jdbcTemplate.update(
                "UPDATE social_accounts SET token_version = token_version + 1 WHERE id = ?", seed.accountId());

        // 6th delivery must be deferred until t0 + 24h (sliding window unaffected by tz/reconnect)
        PubRef sixth = seedPublication(seed, "grabber", t0);
        var denied = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                sixth.id(),
                sixth.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                cursor,
                new Random(9L));
        assertThat(denied.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.DEFER);
        assertThat(denied.reasonCode()).isEqualTo(VkGrabberQueueConfig.REASON_DAILY_CAP);
        assertThat(denied.deferUntil()).isEqualTo(t0.plus(Duration.ofHours(24)));

        // Exactly at t0 + 24h, first send leaves (t - 24h, t] -> granted!
        // Planning the previously unreserved 6th delivery bumps safe_queue_version, so the
        // later attempt must use the version stored after that deferral.
        long sixthVersion = jdbcTemplate.queryForObject(
                "SELECT safe_queue_version FROM publications WHERE id = ?", Long.class, sixth.id());
        var granted = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                sixth.id(),
                sixth.runAt(),
                sixthVersion,
                "pod-1",
                Duration.ofMinutes(3),
                t0.plus(Duration.ofHours(24)),
                new Random(9L));
        assertThat(granted.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
    }

    @Test
    void twoConcurrentWorkersOnlyOneGetsPermitForSingleAccount() throws Exception {
        Seed seed = seedAccount(true, 400, "Europe/Samara");
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        PubRef p1 = seedPublication(seed, "grabber", now);
        PubRef p2 = seedPublication(seed, "grabber", now);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            Future<VkGrabberQueueJdbc.SendPermit> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return queueJdbc.tryAcquireSendPermit(
                        seed.accountId(),
                        p1.id(),
                        p1.runAt(),
                        0L,
                        "worker-1",
                        Duration.ofMinutes(3),
                        now,
                        new Random(1L));
            });
            Future<VkGrabberQueueJdbc.SendPermit> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return queueJdbc.tryAcquireSendPermit(
                        seed.accountId(),
                        p2.id(),
                        p2.runAt(),
                        0L,
                        "worker-2",
                        Duration.ofMinutes(3),
                        now,
                        new Random(2L));
            });
            ready.await();
            go.countDown();

            var r1 = f1.get();
            var r2 = f2.get();
            long grantedCount = List.of(r1, r2).stream()
                    .filter(p -> p.outcome() == VkGrabberQueueJdbc.PermitOutcome.GRANTED)
                    .count();
            long deferredCount = List.of(r1, r2).stream()
                    .filter(p -> p.outcome() == VkGrabberQueueJdbc.PermitOutcome.DEFER)
                    .count();
            assertThat(grantedCount).isEqualTo(1);
            assertThat(deferredCount).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void twoAccountsAreFullyIndependentWhenOneIsPaused() {
        Seed accountA = seedAccount(true, 400, "Europe/Samara");
        Seed accountB = seedAccount(true, 400, "Europe/Moscow");
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

        // Pause account A for 24h (VK error 29)
        jdbcTemplate.update(
                "UPDATE social_accounts SET publish_paused_until = ?, publish_pause_reason = 'vk_error_29' WHERE id = ?",
                Timestamp.from(now.plus(Duration.ofHours(24))),
                accountA.accountId());

        PubRef pubA = seedPublication(accountA, "grabber", now);
        PubRef pubB = seedPublication(accountB, "grabber", now);

        var permitA = queueJdbc.tryAcquireSendPermit(
                accountA.accountId(), pubA.id(), pubA.runAt(), 0L, "pod-1", Duration.ofMinutes(3), now, new Random(1L));
        var permitB = queueJdbc.tryAcquireSendPermit(
                accountB.accountId(), pubB.id(), pubB.runAt(), 0L, "pod-1", Duration.ofMinutes(3), now, new Random(2L));

        assertThat(permitA.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.DEFER);
        assertThat(permitA.reasonCode()).isEqualTo(VkGrabberQueueConfig.REASON_ACCOUNT_PAUSED);
        assertThat(permitB.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
    }

    @Test
    void delayedActualSendAndStaleWorkerAfterRescheduleOrCancel() {
        Seed seed = seedAccount(true, 400, "Europe/Samara");
        Instant t0 = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        PubRef p1 = seedPublication(seed, "grabber", t0);
        PubRef p2 = seedPublication(seed, "grabber", t0);
        PubRef p3 = seedPublication(seed, "grabber", t0);

        queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(
                        new VkGrabberQueueJdbc.DeliveryRef(p1.id(), p1.runAt(), t0),
                        new VkGrabberQueueJdbc.DeliveryRef(p2.id(), p2.runAt(), t0),
                        new VkGrabberQueueJdbc.DeliveryRef(p3.id(), p3.runAt(), t0)),
                Duration.ofHours(24),
                t0,
                new Random(5L));

        // p1 actually sends 20 minutes late -> p2 cannot burst 60s later
        Instant delayed = t0.plus(Duration.ofMinutes(20));
        var grant1 = queueJdbc.tryAcquireSendPermit(
                seed.accountId(), p1.id(), p1.runAt(), 1L, "pod-1", Duration.ofMinutes(3), delayed, new Random(5L));
        assertThat(grant1.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
        queueJdbc.recordSendSuccess(grant1.reservationId(), "-1_100", delayed);

        var defer2 = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p2.id(),
                p2.runAt(),
                1L,
                "pod-1",
                Duration.ofMinutes(3),
                delayed.plusSeconds(60),
                new Random(5L));
        assertThat(defer2.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.DEFER);
        assertThat(defer2.reasonCode()).isEqualTo(VkGrabberQueueConfig.REASON_GAP_WAIT);
        assertThat(defer2.deferUntil()).isAfterOrEqualTo(delayed.plusSeconds(180));

        // Stale worker with version 0 must NOT skip version check when DB version is 1
        var staleZero = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p2.id(),
                p2.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                delayed.plusSeconds(600),
                new Random(5L));
        assertThat(staleZero.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.STALE);

        // Reschedule p2 bumps version (1 -> 2) -> stale worker with version 1 gets STALE
        queueJdbc.rescheduleReservation(p2.id(), p2.runAt(), delayed.plusSeconds(500), "manual_move", delayed);
        var staleReschedule = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p2.id(),
                p2.runAt(),
                1L,
                "pod-1",
                Duration.ofMinutes(3),
                delayed.plusSeconds(600),
                new Random(5L));
        assertThat(staleReschedule.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.STALE);

        // Retry of p2 with current version 2 after an explicit refusal is GRANTED (not stale)
        var retryGrant1 = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p2.id(),
                p2.runAt(),
                2L,
                "pod-1",
                Duration.ofMinutes(3),
                delayed.plusSeconds(600),
                new Random(5L));
        assertThat(retryGrant1.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
        queueJdbc.recordSendRefused(retryGrant1.reservationId(), delayed.plusSeconds(601));
        var retryGrant2 = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p2.id(),
                p2.runAt(),
                2L,
                "pod-1",
                Duration.ofMinutes(3),
                delayed.plusSeconds(602),
                new Random(5L));
        assertThat(retryGrant2.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
        queueJdbc.recordSendRefused(retryGrant2.reservationId(), delayed.plusSeconds(603));

        // Cancel p3 -> stale worker gets STALE
        queueJdbc.cancelReservation(p3.id(), p3.runAt(), delayed, true);
        var staleCancel = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p3.id(),
                p3.runAt(),
                1L,
                "pod-1",
                Duration.ofMinutes(3),
                delayed.plusSeconds(600),
                new Random(5L));
        assertThat(staleCancel.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.STALE);
    }

    @Test
    void unknownOutcomeHoldsSlotAndExplicitRefusalDoesNotConsume() {
        Seed seed = seedAccount(true, 1, "Europe/Samara");
        Instant t0 = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        PubRef p1 = seedPublication(seed, "grabber", t0);
        PubRef p2 = seedPublication(seed, "grabber", t0);

        // Explicit refusal does not consume cap=1
        var g1 = queueJdbc.tryAcquireSendPermit(
                seed.accountId(), p1.id(), p1.runAt(), 0L, "pod-1", Duration.ofMinutes(3), t0, new Random(1L));
        assertThat(g1.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
        queueJdbc.recordSendRefused(g1.reservationId(), t0);

        var g2 = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p2.id(),
                p2.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                t0.plusSeconds(1),
                new Random(1L));
        assertThat(g2.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);

        // Unknown outcome holds the slot (both blocks blind resend of p2 and consumes cap=1 for p1)
        queueJdbc.recordSendUnknownOutcome(g2.reservationId(), t0.plusSeconds(2));

        var p2Again = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p2.id(),
                p2.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                t0.plusSeconds(300),
                new Random(1L));
        assertThat(p2Again.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.DEFER);
        assertThat(p2Again.reasonCode()).isEqualTo(VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME);

        var p1BlockedByCap = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                p1.id(),
                p1.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                t0.plusSeconds(300),
                new Random(1L));
        assertThat(p1BlockedByCap.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.DEFER);
        assertThat(p1BlockedByCap.reasonCode()).isEqualTo(VkGrabberQueueConfig.REASON_DAILY_CAP);
    }

    @Test
    void waitingForSlotNotCancelledBy4hPermissionsRuleAndGrabberFreshnessExpiresAt24h() {
        Seed seed = seedAccount(true, 400, "Europe/Samara");
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Instant fiveHoursAgo = now.minus(Duration.ofHours(5));

        PubRef waitingSlot = seedPublication(seed, "grabber", fiveHoursAgo);
        jdbcTemplate.update(
                "UPDATE publications SET state = 'failed_retryable', error_code = ? WHERE id = ?",
                VkGrabberQueueConfig.REASON_WAITING_SLOT,
                waitingSlot.id());

        // #188 4h rule must NEVER cancel waiting_slot!
        int cancelledByPermissionsRule = incidentJdbc.cancelExpiredWaitingPermissions(seed.accountId(), now);
        assertThat(cancelledByPermissionsRule).isZero();
        String stateAfter = jdbcTemplate.queryForObject(
                "SELECT state FROM publications WHERE id = ?", String.class, waitingSlot.id());
        assertThat(stateAfter).isEqualTo("failed_retryable");

        // Freshness boundary: PT24H
        PubRef grabberPub = seedPublication(seed, "grabber", now);
        PubRef manualPub = seedPublication(seed, "manual", now);
        queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(grabberPub.id(), grabberPub.runAt(), now)),
                Duration.ofHours(24),
                now,
                new Random(3L));

        // 1 second before 24h -> grabberPub is not expired yet
        queueJdbc.expireStaleGrabberReservations(now.plus(Duration.ofHours(24)).minusSeconds(1));
        String gStateBefore = jdbcTemplate.queryForObject(
                "SELECT state FROM publications WHERE id = ?", String.class, grabberPub.id());
        assertThat(gStateBefore).isEqualTo("pending");
        // Exactly at 24h -> grabberPub is cancelled with grabber_expired
        Instant expireTime = now.plus(Duration.ofHours(24));
        assertThat(queueJdbc.expireStaleGrabberReservations(expireTime)).isGreaterThanOrEqualTo(1);
        String gState = jdbcTemplate.queryForObject(
                "SELECT state FROM publications WHERE id = ?", String.class, grabberPub.id());
        String gErr = jdbcTemplate.queryForObject(
                "SELECT error_code FROM publications WHERE id = ?", String.class, grabberPub.id());
        assertThat(gState).isEqualTo("cancelled");
        assertThat(gErr).isEqualTo(VkGrabberQueueConfig.ERROR_GRABBER_EXPIRED);

        // Visible before +24h after cancel, soft-hidden at +24h after cancel (row still in DB)
        assertThat(queueJdbc.isHiddenFromList(
                        grabberPub.id(), grabberPub.runAt(), expireTime.plus(Duration.ofHours(23))))
                .isFalse();
        assertThat(queueJdbc.isHiddenFromList(
                        grabberPub.id(), grabberPub.runAt(), expireTime.plus(Duration.ofHours(24))))
                .isTrue();

        // Manual post untouched
        String mState = jdbcTemplate.queryForObject(
                "SELECT state FROM publications WHERE id = ?", String.class, manualPub.id());
        assertThat(mState).isEqualTo("pending");
        assertThat(queueJdbc.isHiddenFromList(manualPub.id(), manualPub.runAt(), expireTime.plus(Duration.ofDays(30))))
                .isFalse();
    }

    private record Seed(UUID workspaceId, UUID accountId, UUID channelId) {}

    private record PubRef(UUID id, Instant runAt) {}

    private Seed seedAccount(boolean enabled, int dailyLimit, String timezone) {
        UUID userId = UuidV7.generate();
        UUID wsId = UuidV7.generate();
        UUID accId = UuidV7.generate();
        UUID chId = UuidV7.generate();
        jdbcTemplate.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, 'Test')", userId, "vkq-" + userId + "@example.com");
        jdbcTemplate.update("INSERT INTO workspaces (id, name, owner_user_id) VALUES (?, 'ws', ?)", wsId, userId);
        jdbcTemplate.update(
                """
                INSERT INTO social_accounts (
                    id, workspace_id, network, external_user_id, display_name,
                    grabber_safe_queue_enabled, grabber_safe_queue_enabled_at, grabber_daily_limit, timezone
                ) VALUES (?, ?, 'vk', ?, 'VK Acc', ?, ?, ?, ?)
                """,
                accId,
                wsId,
                "vk-user-" + accId,
                enabled,
                enabled ? Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")) : null,
                dailyLimit,
                timezone);
        jdbcTemplate.update(
                """
                INSERT INTO channels (
                    id, workspace_id, social_account_id, network, external_id, type, title, status
                ) VALUES (?, ?, ?, 'vk', ?, 'group', 'Group', 'active')
                """,
                chId,
                wsId,
                accId,
                "-100" + Integer.toUnsignedString(chId.hashCode()));
        return new Seed(wsId, accId, chId);
    }

    private void ensurePartition(Instant at) {
        YearMonth month = YearMonth.from(at.atOffset(ZoneOffset.UTC));
        jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS publications_" + month.toString().replace("-", "_")
                        + " PARTITION OF publications FOR VALUES FROM ('"
                        + month.atDay(1)
                        + " 00:00:00+00') TO ('"
                        + month.plusMonths(1).atDay(1)
                        + " 00:00:00+00')");
    }

    private PubRef seedPublication(Seed seed, String sourceType, Instant runAt) {
        ensurePartition(runAt);
        UUID postId = UuidV7.generate();
        UUID varId = UuidV7.generate();
        UUID pubId = UuidV7.generate();
        jdbcTemplate.update(
                """
                INSERT INTO posts (id, workspace_id, status, base_content, source_type, content_kind)
                VALUES (?, ?, 'scheduled', '{"text":"hello"}'::jsonb, ?, 'post')
                """,
                postId,
                seed.workspaceId(),
                sourceType);
        jdbcTemplate.update(
                "INSERT INTO post_variants (id, post_id, channel_id, network, content) VALUES (?, ?, ?, 'vk', '{}'::jsonb)",
                varId,
                postId,
                seed.channelId());
        jdbcTemplate.update(
                """
                INSERT INTO publications (
                    id, run_at, workspace_id, post_id, variant_id, channel_id,
                    network, idempotency_key, state
                ) VALUES (?, ?, ?, ?, ?, ?, 'vk', ?, 'pending')
                """,
                pubId,
                Timestamp.from(runAt),
                seed.workspaceId(),
                postId,
                varId,
                seed.channelId(),
                "idem-" + pubId);
        return new PubRef(pubId, runAt);
    }
}
