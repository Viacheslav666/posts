package ru.posts.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

@SpringBootTest(classes = PersistenceIntegrationTestApp.class)
@Testcontainers
class VkGrabberQueuePr2IntegrationTest {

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
    private PostRepository postRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void sendTimeExpiryWorksEvenWithoutPriorReservation() {
        Seed seed = seedAccount(true, 400);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant created25hAgo = now.minus(Duration.ofHours(25));
        PubRef unreserved = seedPublication(seed, "grabber", now, created25hAgo);

        var permit = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                unreserved.id(),
                unreserved.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                now,
                new Random(1L));
        assertThat(permit.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.EXPIRED);

        String state = jdbcTemplate.queryForObject(
                "SELECT state FROM publications WHERE id = ?", String.class, unreserved.id());
        String err = jdbcTemplate.queryForObject(
                "SELECT error_code FROM publications WHERE id = ?", String.class, unreserved.id());
        assertThat(state).isEqualTo("cancelled");
        assertThat(err).isEqualTo(VkGrabberQueueConfig.ERROR_GRABBER_EXPIRED);
    }

    @Test
    void postListAndCalendarHideGrabberPostsCancelledOver24hAgoButNeverManual() {
        Seed seed = seedAccount(true, 400);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        PubRef hiddenGrabber = seedPublication(seed, "grabber", now, now);
        PubRef recentCancelledGrabber = seedPublication(seed, "rss", now, now);
        PubRef cancelledManual = seedPublication(seed, "manual", now, now);

        jdbcTemplate.update(
                "UPDATE publications SET state = 'cancelled', safe_queue_expired_hidden_at = ? WHERE id = ?",
                Timestamp.from(now.minus(Duration.ofMinutes(5))),
                hiddenGrabber.id());
        jdbcTemplate.update(
                "UPDATE publications SET state = 'cancelled', safe_queue_expired_hidden_at = ? WHERE id = ?",
                Timestamp.from(now.plus(Duration.ofHours(12))),
                recentCancelledGrabber.id());
        jdbcTemplate.update(
                "UPDATE publications SET state = 'cancelled', safe_queue_expired_hidden_at = ? WHERE id = ?",
                Timestamp.from(now.minus(Duration.ofDays(2))),
                cancelledManual.id());

        List<UUID> searchIds =
                postRepository.search(seed.workspaceId(), null, null, null, null, null, null, null, null).stream()
                        .map(PostEntity::getId)
                        .toList();
        assertThat(searchIds).doesNotContain(hiddenGrabber.postId());
        assertThat(searchIds).contains(recentCancelledGrabber.postId(), cancelledManual.postId());

        List<UUID> calIds =
                postRepository
                        .searchCalendar(seed.workspaceId(), null, null, null, null, null, null, null, null)
                        .stream()
                        .map(PostEntity::getId)
                        .toList();
        assertThat(calIds).doesNotContain(hiddenGrabber.postId());
        assertThat(calIds).contains(recentCancelledGrabber.postId(), cancelledManual.postId());

        // Row still exists in DB (soft-hide, never deleted).
        Integer stillInDb = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM posts WHERE id = ?", Integer.class, hiddenGrabber.postId());
        assertThat(stillInDb).isEqualTo(1);
    }

    @Test
    void staggerOverdueUsesShared180To300PlannerWhenModeOnAndLeavesOtherAccountUntouched() {
        Seed accountA = seedAccount(true, 400);
        Seed accountB = seedAccount(true, 400);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant overdueAt = now.minus(Duration.ofHours(1));

        PubRef a1 = seedPublication(accountA, "grabber", overdueAt, overdueAt);
        PubRef a2 = seedPublication(accountA, "grabber", overdueAt.plusSeconds(10), overdueAt);
        PubRef a3 = seedPublication(accountA, "rss", overdueAt.plusSeconds(20), overdueAt);
        PubRef b1 = seedPublication(accountB, "grabber", overdueAt, overdueAt);

        int staggered = incidentJdbc.staggerOverduePublications(accountA.accountId(), now, new Random(19L));
        assertThat(staggered).isEqualTo(3);

        List<Instant> aSlots = List.of(slotAt(a1.id()), slotAt(a2.id()), slotAt(a3.id()));
        assertThat(aSlots.get(0)).isAfterOrEqualTo(now);
        for (int i = 1; i < aSlots.size(); i++) {
            long gap = Duration.between(aSlots.get(i - 1), aSlots.get(i)).toSeconds();
            assertThat(gap).isBetween(180L, 300L);
        }
        // Account B untouched!
        Timestamp bNext = jdbcTemplate.queryForObject(
                "SELECT next_attempt_at FROM publications WHERE id = ?", Timestamp.class, b1.id());
        assertThat(bNext).isNull();
    }

    @Test
    void stuckUnknownOutcomeFlaggedVisiblyWithoutResend() {
        Seed seed = seedAccount(true, 400);
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        PubRef pub = seedPublication(seed, "grabber", t0, t0);

        var permit = queueJdbc.tryAcquireSendPermit(
                seed.accountId(), pub.id(), pub.runAt(), 0L, "pod-1", Duration.ofMinutes(3), t0, new Random(2L));
        assertThat(permit.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
        queueJdbc.recordSendUnknownOutcome(permit.reservationId(), t0);

        // At +10 min: not stuck yet (threshold 15m)
        assertThat(queueJdbc.flagStuckUnknownOutcome(t0.plus(Duration.ofMinutes(10)), Duration.ofMinutes(15)))
                .isZero();
        // At +16 min: flagged visibly
        assertThat(queueJdbc.flagStuckUnknownOutcome(t0.plus(Duration.ofMinutes(16)), Duration.ofMinutes(15)))
                .isEqualTo(1);
        String errCode =
                jdbcTemplate.queryForObject("SELECT error_code FROM publications WHERE id = ?", String.class, pub.id());
        assertThat(errCode).isEqualTo(VkGrabberQueueConfig.ERROR_UNKNOWN_OUTCOME_STUCK);
    }

    @Test
    void explainQueryPlansUseIndexesAt10000TasksScale() {
        Seed targetAccount = seedAccount(true, 400);
        Seed noiseAccount = seedAccount(true, 400);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        // Seed 10,000 reservation rows across accounts (3,000 on target, 7,000 on noise)
        List<Object[]> batch = new ArrayList<>(10_000);
        for (int i = 0; i < 10_000; i++) {
            UUID acc = i < 3000 ? targetAccount.accountId() : noiseAccount.accountId();
            Instant slot = now.minus(Duration.ofDays(5)).plusSeconds(i * 60L);
            String state = (i % 4 == 0) ? "reserved" : "consumed";
            Instant expires = "reserved".equals(state) ? now.plus(Duration.ofHours(12)) : null;
            batch.add(new Object[] {
                UuidV7.generate(),
                acc,
                UuidV7.generate(),
                Timestamp.from(now),
                Timestamp.from(slot),
                state,
                "consumed".equals(state) ? Timestamp.from(slot) : null,
                Timestamp.from(now),
                expires == null ? null : Timestamp.from(expires),
                Timestamp.from(now),
                Timestamp.from(now)
            });
        }
        jdbcTemplate.batchUpdate(
                """
                INSERT INTO vk_grabber_slot_reservations (
                    id, social_account_id, publication_id, publication_run_at,
                    slot_at, state, actual_sent_at, queued_at, expires_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                batch);
        jdbcTemplate.execute("ANALYZE vk_grabber_slot_reservations");

        String windowPlan = String.join(
                "\n",
                jdbcTemplate.queryForList(
                        """
                        EXPLAIN SELECT COALESCE(actual_sent_at, slot_at) AS ts
                        FROM vk_grabber_slot_reservations
                        WHERE social_account_id = ?
                          AND state IN ('reserved', 'in_flight', 'consumed', 'unknown_outcome')
                          AND COALESCE(actual_sent_at, slot_at) > ?
                        ORDER BY ts ASC
                        """,
                        String.class,
                        targetAccount.accountId(),
                        Timestamp.from(now.minus(Duration.ofHours(24)))));
        assertThat(windowPlan).contains("idx_vk_grabber_slot_account_window");
        assertThat(windowPlan).doesNotContain("Seq Scan on vk_grabber_slot_reservations");

        String expirePlan = String.join(
                "\n",
                jdbcTemplate.queryForList(
                        """
                        EXPLAIN SELECT id, publication_id, publication_run_at
                        FROM vk_grabber_slot_reservations
                        WHERE state = 'reserved'
                          AND expires_at IS NOT NULL
                          AND expires_at <= ?
                        """,
                        String.class,
                        Timestamp.from(now)));
        assertThat(expirePlan).contains("idx_vk_grabber_slot_expires");
        assertThat(expirePlan).doesNotContain("Seq Scan on vk_grabber_slot_reservations");
    }

    @Test
    void unreservedDeliveryDefersToRandomPlannedSlotInsteadOfGrantingAt180s() {
        Seed seed = seedAccount(true, 400);
        Instant t0 = Instant.parse("2026-12-31T10:00:00Z");
        PubRef p1 = seedPublication(seed, "grabber", t0, t0);
        PubRef p2 = seedPublication(seed, "grabber", t0.plusSeconds(10), t0.plusSeconds(10));

        // p1 is reserved and sent at t0
        queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(p1.id(), p1.runAt(), t0)),
                Duration.ofHours(24),
                t0,
                new Random(1L));
        var g1 = queueJdbc.tryAcquireSendPermit(
                seed.accountId(), p1.id(), p1.runAt(), 1L, "pod-1", Duration.ofMinutes(3), t0, new Random(1L));
        assertThat(g1.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
        queueJdbc.recordSendSuccess(g1.reservationId(), "vk_1", t0);

        // p2 has NO reservation and arrives at t0 + 185s (just past 180s minimum).
        // With deterministic RNG producing > 185s gap, p2 must get a planned reservation and DEFER.
        Instant at185 = t0.plusSeconds(185);
        Random fixedHigh = new Random() {
            @Override
            public int nextInt(int bound) {
                return bound - 1; // max gap = 300s
            }
        };
        var p2Permit = queueJdbc.tryAcquireSendPermit(
                seed.accountId(), p2.id(), p2.runAt(), 0L, "pod-1", Duration.ofMinutes(3), at185, fixedHigh);
        assertThat(p2Permit.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.DEFER);
        assertThat(p2Permit.deferUntil()).isEqualTo(t0.plusSeconds(300));
        Integer resCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM vk_grabber_slot_reservations WHERE publication_id = ? AND state = 'reserved'",
                Integer.class,
                p2.id());
        assertThat(resCount).isEqualTo(1);
    }

    @Test
    void enableModeLeavesPreExistingQueueUntouchedAndQueuesOnlyPostEnableDeliveries() {
        Seed seed = seedAccount(false, 2);
        Instant now = Instant.parse("2026-12-31T12:00:00Z");

        // 2 already-succeeded VK wall posts (1 manual, 1 grabber) in the last 24h -> hits daily limit = 2
        PubRef doneManual =
                seedPublication(seed, "manual", now.minus(Duration.ofHours(3)), now.minus(Duration.ofHours(3)));
        PubRef doneGrabber = seedPublication(seed, "grabber", now.minusSeconds(120), now.minusSeconds(120));
        jdbcTemplate.update(
                "UPDATE publications SET state = 'succeeded', remote_post_id = 'vk_d1', published_at = ? WHERE id = ?",
                Timestamp.from(now.minus(Duration.ofHours(3))),
                doneManual.id());
        jdbcTemplate.update(
                "UPDATE publications SET state = 'succeeded', remote_post_id = 'vk_d2', published_at = ? WHERE id = ?",
                Timestamp.from(now.minusSeconds(120)),
                doneGrabber.id());

        // Pre-existing grabber posts (including one >24h old) + manual post created BEFORE enabling
        PubRef preExisting = seedPublication(seed, "grabber", now, now.minus(Duration.ofMinutes(5)));
        PubRef preExistingOld = seedPublication(seed, "grabber", now, now.minus(Duration.ofHours(30)));
        PubRef manual = seedPublication(seed, "manual", now, now.minus(Duration.ofMinutes(1)));

        var first = queueJdbc.enableSafeQueueMode(seed.accountId(), 2, "Europe/Samara", now, new Random(3L));
        assertThat(first.reservedDeliveries()).isEqualTo(0);

        // Pre-existing deliveries must NOT get reservations, next_attempt_at shifts, or cancellation
        for (PubRef pre : List.of(preExisting, preExistingOld, manual)) {
            Integer res = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM vk_grabber_slot_reservations WHERE publication_id = ?",
                    Integer.class,
                    pre.id());
            assertThat(res).isEqualTo(0);
            String state =
                    jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, pre.id());
            assertThat(state).isEqualTo("pending");
            Timestamp nextAttempt = jdbcTemplate.queryForObject(
                    "SELECT next_attempt_at FROM publications WHERE id = ?", Timestamp.class, pre.id());
            assertThat(nextAttempt).isNull();
        }

        // Pre-existing grabber deliveries bypass the queue on send (even when >24h old!)
        var prePermit = queueJdbc.tryAcquireSendPermit(
                seed.accountId(),
                preExistingOld.id(),
                preExistingOld.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                now,
                new Random(3L));
        assertThat(prePermit.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.BYPASS_MODE_OFF);

        // Post-enable grabber delivery created at/after enabledAt IS reserved by bootstrap and respects
        // the cap=2 already consumed by doneManual + doneGrabber!
        PubRef postEnable = seedPublication(seed, "grabber", now, now.plusSeconds(1));
        var second = queueJdbc.bootstrapEnabledAccount(seed.accountId(), now.plusSeconds(1), new Random(3L));
        assertThat(second.reservedDeliveries()).isEqualTo(1);
        Instant postSlot = slotAt(postEnable.id());
        assertThat(postSlot).isAfterOrEqualTo(now.minus(Duration.ofHours(3)).plus(Duration.ofHours(24)));

        // Idempotent second bootstrap does nothing
        var third = queueJdbc.bootstrapEnabledAccount(seed.accountId(), now.plusSeconds(2), new Random(3L));
        assertThat(third.reservedDeliveries()).isEqualTo(0);
    }

    @Test
    void permanentFailureAndWaitingPermissionsCancelReleaseReservationsAndFreeCap() {
        Seed seed = seedAccount(true, 1);
        Instant t0 = Instant.parse("2026-12-31T10:00:00Z");
        PubRef pFail = seedPublication(seed, "grabber", t0, t0);
        PubRef pWp = seedPublication(seed, "grabber", t0.plusSeconds(10), t0.plusSeconds(10));
        PubRef pNext = seedPublication(seed, "grabber", t0.plusSeconds(20), t0.plusSeconds(20));

        queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(
                        new VkGrabberQueueJdbc.DeliveryRef(pFail.id(), pFail.runAt(), t0),
                        new VkGrabberQueueJdbc.DeliveryRef(pWp.id(), pWp.runAt(), t0)),
                Duration.ofHours(24),
                t0,
                new Random(4L));

        // Permanent failure releases reservation
        var client = org.springframework.jdbc.core.simple.JdbcClient.create(jdbcTemplate);
        PublicationLifecycleJdbc lifecycle = new PublicationLifecycleJdbc(client);
        lifecycle.markFailedPermanent(pFail.id(), pFail.runAt(), "permanent_err", "Permanent error");
        String failResState = jdbcTemplate.queryForObject(
                "SELECT state FROM vk_grabber_slot_reservations WHERE publication_id = ?", String.class, pFail.id());
        assertThat(failResState).isEqualTo("released");

        // #188 4h waiting_permissions cancel cancels reservation and sets 24h soft-hide
        jdbcTemplate.update(
                "UPDATE publications SET state = 'waiting_permissions', run_at = ? WHERE id = ?",
                Timestamp.from(pWp.runAt()),
                pWp.id());
        VkAccountIncidentJdbc incident = new VkAccountIncidentJdbc(client);
        int cancelledWp = incident.cancelExpiredWaitingPermissions(seed.accountId(), t0.plus(Duration.ofHours(5)));
        assertThat(cancelledWp).isEqualTo(1);
        String wpResState = jdbcTemplate.queryForObject(
                "SELECT state FROM vk_grabber_slot_reservations WHERE publication_id = ?", String.class, pWp.id());
        assertThat(wpResState).isEqualTo("cancelled");
        Timestamp hideAt = jdbcTemplate.queryForObject(
                "SELECT safe_queue_expired_hidden_at FROM publications WHERE id = ?", Timestamp.class, pWp.id());
        assertThat(hideAt).isNotNull();

        // Now dailyLimit=1 is completely free for pNext!
        var nextRes = queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(pNext.id(), pNext.runAt(), t0.plusSeconds(30))),
                Duration.ofHours(24),
                t0.plusSeconds(30),
                new Random(5L));
        assertThat(nextRes.planned()).hasSize(1);
        assertThat(nextRes.planned().getFirst().slotAt()).isEqualTo(t0.plusSeconds(30));
    }

    @Test
    void unknownOutcomeReconcileReleaseReplansToFutureSlotWithoutImmediateResend() {
        Seed seed = seedAccount(true, 400);
        Instant t0 = Instant.parse("2026-12-31T10:00:00Z");
        PubRef p = seedPublication(seed, "grabber", t0, t0);
        queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(p.id(), p.runAt(), t0)),
                Duration.ofHours(24),
                t0,
                new Random(6L));
        var g = queueJdbc.tryAcquireSendPermit(
                seed.accountId(), p.id(), p.runAt(), 1L, "pod-1", Duration.ofMinutes(3), t0, new Random(6L));
        queueJdbc.recordSendUnknownOutcome(g.reservationId(), t0.plusSeconds(5));

        // Before 2m safe delay -> not returned as candidate
        assertThat(queueJdbc.findUnknownOutcomeCandidates(t0.plusSeconds(60), Duration.ofMinutes(2), 50))
                .noneMatch(c -> c.publicationId().equals(p.id()));

        // After 2m safe delay -> returned as candidate
        Instant tReconcile = t0.plusSeconds(150);
        assertThat(queueJdbc.findUnknownOutcomeCandidates(tReconcile, Duration.ofMinutes(2), 50))
                .anyMatch(c -> c.publicationId().equals(p.id()));

        // Releasing and replanning puts delivery in a new future slot >= 180s ahead
        var newSlot = queueJdbc.releaseUnknownOutcomeAndReplan(
                seed.accountId(), p.id(), p.runAt(), tReconcile, new Random(7L));
        assertThat(newSlot).isPresent();
        assertThat(newSlot.get()).isAfterOrEqualTo(tReconcile.plusSeconds(180));
        assertThat(newSlot.get()).isBeforeOrEqualTo(tReconcile.plusSeconds(300));
        String pubState =
                jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, p.id());
        assertThat(pubState).isEqualTo("pending");
    }

    @Test
    void freshnessAppliesOnlyToPostEnableQueuedGrabberDeliveriesAndNeverTouchesPreEnableOrModeOff() {
        Seed seedOff = seedAccount(false, 400);
        Seed seedOn = seedAccount(false, 400);
        Instant enabledAt = Instant.parse("2026-12-30T09:00:00Z");
        Instant createdPost = Instant.parse("2026-12-30T10:00:00Z");
        Instant now = createdPost.plus(Duration.ofHours(10)); // 10h after createdPost

        queueJdbc.enableSafeQueueMode(seedOn.accountId(), 400, "Europe/Samara", enabledAt, new Random(1L));

        UUID ruleId = UuidV7.generate();
        UUID projectId = UuidV7.generate();
        UUID ownerId = jdbcTemplate.queryForObject(
                "SELECT owner_user_id FROM workspaces WHERE id = ?", UUID.class, seedOn.workspaceId());
        jdbcTemplate.update(
                "INSERT INTO projects (id, workspace_id, name) VALUES (?, ?, 'freshness')",
                projectId,
                seedOn.workspaceId());
        jdbcTemplate.update(
                """
                INSERT INTO automation_rules (
                    id, workspace_id, project_id, type, name, config, target_channel_id, status, created_by
                ) VALUES (?, ?, ?, 'grabber', 'Short TTL', '{"schedule":{"freshness_hours":6}}'::jsonb, ?, 'active', ?)
                """,
                ruleId,
                seedOn.workspaceId(),
                projectId,
                seedOn.channelId(),
                ownerId);

        PubRef modeOffOld = seedPublication(
                seedOff, "grabber", createdPost.minus(Duration.ofDays(2)), createdPost.minus(Duration.ofDays(2)));
        PubRef preEnableOld = seedPublication(
                seedOn, "grabber", enabledAt.minus(Duration.ofDays(2)), enabledAt.minus(Duration.ofDays(2)));
        PubRef postEnableStale = seedPublication(seedOn, "grabber", createdPost, createdPost);
        jdbcTemplate.update(
                "UPDATE posts SET source_ref = CAST(? AS jsonb) WHERE id = ?",
                "{\"ruleId\":\"" + ruleId + "\"}",
                postEnableStale.postId());
        PubRef postEnableFresh = seedPublication(seedOn, "grabber", createdPost, createdPost);
        PubRef manualOld = seedPublication(
                seedOn, "manual", createdPost.minus(Duration.ofDays(2)), createdPost.minus(Duration.ofDays(2)));

        int count = queueJdbc.countStaleGrabberDeliveries(now);
        assertThat(count).isGreaterThanOrEqualTo(1);

        queueJdbc.expireStaleGrabberDeliveries(now);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM publications WHERE id = ?", String.class, postEnableStale.id()))
                .isEqualTo("cancelled");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM publications WHERE id = ?", String.class, modeOffOld.id()))
                .isEqualTo("pending");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM publications WHERE id = ?", String.class, preEnableOld.id()))
                .isEqualTo("pending");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM publications WHERE id = ?", String.class, postEnableFresh.id()))
                .isEqualTo("pending");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM publications WHERE id = ?", String.class, manualOld.id()))
                .isEqualTo("pending");
    }

    @Test
    void replanPreservesStoredPerDeliveryExpiryAndPerRuleTtl() {
        Seed seed = seedAccount(true, 400);
        Instant t0 = Instant.parse("2026-12-31T10:00:00Z");
        PubRef p = seedPublication(seed, "grabber", t0, t0);
        Duration customTtl = Duration.ofHours(6);
        queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(p.id(), p.runAt(), t0)),
                customTtl,
                t0,
                new Random(8L));
        Instant expectedExpiry = t0.plus(customTtl);

        queueJdbc.replanAccountDeliveries(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(p.id(), p.runAt(), t0.plus(Duration.ofHours(1)))),
                t0.plus(Duration.ofHours(1)),
                "pause_replan",
                t0.plus(Duration.ofMinutes(30)),
                new Random(9L));

        assertThat(queueJdbc.activeReservationExpiresAt(p.id())).contains(expectedExpiry);
    }

    private Instant slotAt(UUID pubId) {
        return jdbcTemplate
                .queryForObject("SELECT next_attempt_at FROM publications WHERE id = ?", Timestamp.class, pubId)
                .toInstant();
    }

    private record Seed(UUID workspaceId, UUID accountId, UUID channelId) {}

    private record PubRef(UUID id, UUID postId, Instant runAt) {}

    private Seed seedAccount(boolean enabled, int dailyLimit) {
        UUID userId = UuidV7.generate();
        UUID wsId = UuidV7.generate();
        UUID accId = UuidV7.generate();
        UUID chId = UuidV7.generate();
        jdbcTemplate.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, 'Test')", userId, "pr2-" + userId + "@example.com");
        jdbcTemplate.update("INSERT INTO workspaces (id, name, owner_user_id) VALUES (?, 'ws', ?)", wsId, userId);
        jdbcTemplate.update(
                """
                INSERT INTO social_accounts (
                    id, workspace_id, network, external_user_id, display_name,
                    grabber_safe_queue_enabled, grabber_safe_queue_enabled_at, grabber_daily_limit, timezone
                ) VALUES (?, ?, 'vk', ?, 'VK Acc', ?, ?, ?, 'Europe/Samara')
                """,
                accId,
                wsId,
                "vk-pr2-" + accId,
                enabled,
                enabled ? Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")) : null,
                dailyLimit);
        jdbcTemplate.update(
                """
                INSERT INTO channels (
                    id, workspace_id, social_account_id, network, external_id, type, title, status
                ) VALUES (?, ?, ?, 'vk', ?, 'group', 'Group', 'active')
                """,
                chId,
                wsId,
                accId,
                "-200" + Integer.toUnsignedString(chId.hashCode()));
        return new Seed(wsId, accId, chId);
    }

    private void ensurePartition(Instant at) {
        YearMonth month = YearMonth.from(at.atOffset(ZoneOffset.UTC));
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS publications_"
                + month.toString().replace("-", "_")
                + " PARTITION OF publications FOR VALUES FROM ('"
                + month.atDay(1)
                + " 00:00:00+00') TO ('"
                + month.plusMonths(1).atDay(1)
                + " 00:00:00+00')");
    }

    private PubRef seedPublication(Seed seed, String sourceType, Instant runAt, Instant createdAt) {
        ensurePartition(runAt);
        UUID postId = UuidV7.generate();
        UUID varId = UuidV7.generate();
        UUID pubId = UuidV7.generate();
        jdbcTemplate.update(
                """
                INSERT INTO posts (id, workspace_id, status, base_content, source_type, content_kind, scheduled_at)
                VALUES (?, ?, 'scheduled', '{"text":"hello"}'::jsonb, ?, 'post', ?)
                """,
                postId,
                seed.workspaceId(),
                sourceType,
                Timestamp.from(runAt));
        jdbcTemplate.update(
                "INSERT INTO post_variants (id, post_id, channel_id, network, content) VALUES (?, ?, ?, 'vk', '{}'::jsonb)",
                varId,
                postId,
                seed.channelId());
        jdbcTemplate.update(
                """
                INSERT INTO publications (
                    id, run_at, workspace_id, post_id, variant_id, channel_id,
                    network, idempotency_key, state, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'vk', ?, 'pending', ?)
                """,
                pubId,
                Timestamp.from(runAt),
                seed.workspaceId(),
                postId,
                varId,
                seed.channelId(),
                "idem-" + pubId,
                Timestamp.from(createdAt));
        return new PubRef(pubId, postId, runAt);
    }

    @Test
    void permanentFailureReleasesUnknownOutcomeReservation() {
        Seed seed = seedAccount(true, 400);
        Instant t0 = Instant.parse("2026-12-31T10:00:00Z");
        PubRef p = seedPublication(seed, "grabber", t0, t0);
        jdbcTemplate.update(
                """
                INSERT INTO vk_grabber_slot_reservations (
                    id, social_account_id, publication_id, publication_run_at, slot_at, state, updated_at
                ) VALUES (?, ?, ?, ?, ?, 'unknown_outcome', ?)
                """,
                UuidV7.generate(),
                seed.accountId(),
                p.id(),
                Timestamp.from(p.runAt()),
                Timestamp.from(t0),
                Timestamp.from(t0));
        var lifecycle =
                new PublicationLifecycleJdbc(org.springframework.jdbc.core.simple.JdbcClient.create(jdbcTemplate));
        lifecycle.markFailedPermanent(p.id(), p.runAt(), "permanent_err", "Permanent error");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM vk_grabber_slot_reservations WHERE publication_id = ?",
                        String.class,
                        p.id()))
                .isEqualTo("released");
        assertThat(jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, p.id()))
                .isEqualTo("failed_permanent");
        // Neither the reconciler nor the stuck alert sees it any more.
        assertThat(queueJdbc.findUnknownOutcomeCandidates(t0.plus(Duration.ofHours(1)), Duration.ofMinutes(2), 50))
                .noneMatch(c -> c.publicationId().equals(p.id()));
    }

    @Test
    void staleGrabberCountSqlMatchesPerRuleTtlSemantics() {
        Seed seed = seedAccount(true, 400);
        Instant created = Instant.parse("2026-12-29T00:00:00Z");
        Instant now = created.plus(Duration.ofHours(10));
        UUID projectId = UuidV7.generate();
        UUID ownerId = jdbcTemplate.queryForObject(
                "SELECT owner_user_id FROM workspaces WHERE id = ?", UUID.class, seed.workspaceId());
        jdbcTemplate.update(
                "INSERT INTO projects (id, workspace_id, name) VALUES (?, ?, 'count')", projectId, seed.workspaceId());

        int before = queueJdbc.countStaleGrabberDeliveries(now);
        List<UUID> stale = new ArrayList<>();
        List<UUID> fresh = new ArrayList<>();
        // rule config, expected stale?
        String[][] rules = {
            {"{\"schedule\":{\"freshness_hours\":6}}", "stale"},
            {"{\"schedule\":{\"freshness_ttl\":\"PT6H\"}}", "stale"},
            {"{\"schedule\":{\"freshness_ttl\":\"PT9H30M\"}}", "stale"},
            {"{\"schedule\":{\"freshness_ttl\":\"P1D\"}}", "fresh"},
            {"{\"schedule\":{\"freshness_ttl\":\"PT12H\"}}", "fresh"},
            {"{\"schedule\":{\"freshness_ttl\":\"garbage\",\"freshness_hours\":6}}", "stale"},
            {"{\"schedule\":{\"freshness_ttl\":\"PT0S\"}}", "fresh"},
            {"{\"schedule\":{\"freshness_ttl\":\"P1DT\"}}", "fresh"},
            {"{\"schedule\":{\"freshness_ttl\":\"-PT1H\"}}", "fresh"},
            {"{}", "fresh"},
        };
        for (String[] rule : rules) {
            UUID ruleId = UuidV7.generate();
            jdbcTemplate.update(
                    """
                    INSERT INTO automation_rules (
                        id, workspace_id, project_id, type, name, config, target_channel_id, status, created_by
                    ) VALUES (?, ?, ?, 'grabber', 'ttl', CAST(? AS jsonb), ?, 'active', ?)
                    """,
                    ruleId,
                    seed.workspaceId(),
                    projectId,
                    rule[0],
                    seed.channelId(),
                    ownerId);
            PubRef pub = seedPublication(seed, "grabber", created, created);
            jdbcTemplate.update(
                    "UPDATE posts SET source_ref = CAST(? AS jsonb) WHERE id = ?",
                    "{\"ruleId\":\"" + ruleId + "\"}",
                    pub.postId());
            (rule[1].equals("stale") ? stale : fresh).add(pub.id());
        }
        PubRef oldNoRule =
                seedPublication(seed, "rss", created.minus(Duration.ofHours(20)), created.minus(Duration.ofHours(20)));
        stale.add(oldNoRule.id());
        PubRef manualOld =
                seedPublication(seed, "manual", created.minus(Duration.ofDays(3)), created.minus(Duration.ofDays(3)));
        fresh.add(manualOld.id());

        int counted = queueJdbc.countStaleGrabberDeliveries(now);
        assertThat(counted - before).isEqualTo(stale.size());

        // The SQL count agrees with the sweep, which uses the Java TTL parsing.
        int swept = queueJdbc.expireStaleGrabberDeliveries(now);
        assertThat(swept).isEqualTo(counted);
        for (UUID id : stale) {
            assertThat(jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, id))
                    .as("stale %s", id)
                    .isEqualTo("cancelled");
        }
        for (UUID id : fresh) {
            assertThat(jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, id))
                    .as("fresh %s", id)
                    .isEqualTo("pending");
        }
    }

    @Test
    void waitingPermissionsCancelOnModeOnAccountKeepsReservationAndPublicationOutcome() {
        Seed on = seedAccount(true, 400);
        Seed off = seedAccount(false, 400);
        Instant t0 = Instant.parse("2026-12-31T10:00:00Z");
        for (Seed seed : List.of(on, off)) {
            PubRef p = seedPublication(seed, "grabber", t0, t0);
            jdbcTemplate.update(
                    """
                    INSERT INTO vk_grabber_slot_reservations (
                        id, social_account_id, publication_id, publication_run_at, slot_at, state
                    ) VALUES (?, ?, ?, ?, ?, 'reserved')
                    """,
                    UuidV7.generate(),
                    seed.accountId(),
                    p.id(),
                    Timestamp.from(p.runAt()),
                    Timestamp.from(t0));
            jdbcTemplate.update("UPDATE publications SET state = 'waiting_permissions' WHERE id = ?", p.id());
            assertThat(incidentJdbc.cancelExpiredWaitingPermissions(seed.accountId(), t0.plus(Duration.ofHours(5))))
                    .isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, p.id()))
                    .isEqualTo("cancelled");
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT state FROM vk_grabber_slot_reservations WHERE publication_id = ?",
                            String.class,
                            p.id()))
                    .isEqualTo("cancelled");
            // Not yet past the threshold: nothing cancelled.
            assertThat(incidentJdbc.cancelExpiredWaitingPermissions(seed.accountId(), t0.plus(Duration.ofHours(1))))
                    .isEqualTo(0);
        }
    }

    @Test
    void dualWindowLimitCountsAllVkWallSourcesExcludesStoriesAndOtherNetworksAndResetsAtAccountMidnight() {
        Seed accA = seedAccount(true, 5);
        Seed accB = seedAccount(true, 1);

        // 22:00 Samara (UTC+4) on 2027-01-02 = 2027-01-02T18:00:00Z
        Instant t22 = Instant.parse("2027-01-02T18:00:00Z");

        // 5 succeeded VK wall publications from 5 different sources -> fills accA dailyLimit = 5
        String[] sources = {"manual", "grabber", "rss", "crosspost", "autopub"};
        for (int i = 0; i < sources.length; i++) {
            Instant sentAt = t22.plusSeconds(i * 60L);
            PubRef pub = seedPublication(accA, sources[i], sentAt, sentAt);
            jdbcTemplate.update(
                    "UPDATE publications SET state = 'succeeded', remote_post_id = ?, published_at = ? WHERE id = ?",
                    "vk_all_" + i,
                    Timestamp.from(sentAt),
                    pub.id());
        }

        // Non-counted publications on accA: a VK story and a TG post (must NOT consume budget)
        PubRef vkStory = seedPublication(accA, "grabber", t22.plusSeconds(300), t22.plusSeconds(300));
        jdbcTemplate.update("UPDATE posts SET content_kind = 'story' WHERE id = ?", vkStory.postId());
        jdbcTemplate.update(
                "UPDATE publications SET state = 'succeeded', remote_post_id = 'vk_story', published_at = ? WHERE id = ?",
                Timestamp.from(t22.plusSeconds(300)),
                vkStory.id());

        UUID tgChannelId = UuidV7.generate();
        jdbcTemplate.update(
                """
                INSERT INTO channels (
                    id, workspace_id, social_account_id, network, external_id, type, title, status
                ) VALUES (?, ?, ?, 'tg', ?, 'channel', 'TG', 'active')
                """,
                tgChannelId,
                accA.workspaceId(),
                accA.accountId(),
                "tg-" + tgChannelId);
        UUID tgPostId = UuidV7.generate();
        UUID tgVarId = UuidV7.generate();
        UUID tgPubId = UuidV7.generate();
        jdbcTemplate.update(
                "INSERT INTO posts (id, workspace_id, status, base_content, source_type, content_kind) VALUES (?, ?, 'published', '{}'::jsonb, 'manual', 'post')",
                tgPostId,
                accA.workspaceId());
        jdbcTemplate.update(
                "INSERT INTO post_variants (id, post_id, channel_id, network, content) VALUES (?, ?, ?, 'tg', '{}'::jsonb)",
                tgVarId,
                tgPostId,
                tgChannelId);
        jdbcTemplate.update(
                """
                INSERT INTO publications (
                    id, run_at, workspace_id, post_id, variant_id, channel_id,
                    network, idempotency_key, state, published_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'tg', ?, 'succeeded', ?, ?)
                """,
                tgPubId,
                Timestamp.from(t22),
                accA.workspaceId(),
                tgPostId,
                tgVarId,
                tgChannelId,
                "tg-" + tgPubId,
                Timestamp.from(t22),
                Timestamp.from(t22));

        // At 00:05 Samara on 2027-01-03 (20:05Z), calendar day 2027-01-03 has 0 posts,
        // but sliding 24h still has all 5 -> accA grabber post is deferred to t22 + 24h!
        Instant afterMidnightSamara = Instant.parse("2027-01-02T20:05:00Z");
        PubRef gA = seedPublication(accA, "grabber", afterMidnightSamara, afterMidnightSamara);
        var resA = queueJdbc.reserveBatch(
                accA.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(gA.id(), gA.runAt(), afterMidnightSamara)),
                Duration.ofHours(48),
                afterMidnightSamara,
                new Random(1L));
        assertThat(resA.planned()).hasSize(1);
        assertThat(resA.planned().getFirst().slotAt()).isEqualTo(t22.plus(Duration.ofHours(24)));
        assertThat(resA.planned().getFirst().shiftReason()).isEqualTo(VkGrabberQueueConfig.REASON_DAILY_CAP);

        // Account B is completely independent and gets immediate slot at afterMidnightSamara!
        PubRef gB = seedPublication(accB, "grabber", afterMidnightSamara, afterMidnightSamara);
        var resB = queueJdbc.reserveBatch(
                accB.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(gB.id(), gB.runAt(), afterMidnightSamara)),
                Duration.ofHours(48),
                afterMidnightSamara,
                new Random(1L));
        assertThat(resB.planned()).hasSize(1);
        assertThat(resB.planned().getFirst().slotAt()).isEqualTo(afterMidnightSamara);

        // Release gA's future reservation and raise accA limit to 6 -> gA2 gets immediate slot
        // even with 5 succeeded VK wall posts + 1 VK story + 1 TG post (proving story & TG excluded)!
        queueJdbc.cancelReservation(gA.id(), gA.runAt(), afterMidnightSamara, false);
        queueJdbc.updateAccountSettings(accA.accountId(), true, 6, "Europe/Samara");
        PubRef gA2 = seedPublication(accA, "grabber", afterMidnightSamara, afterMidnightSamara);
        var permitA2 = queueJdbc.tryAcquireSendPermit(
                accA.accountId(),
                gA2.id(),
                gA2.runAt(),
                0L,
                "pod-1",
                Duration.ofMinutes(3),
                afterMidnightSamara,
                new Random(2L));
        assertThat(permitA2.outcome()).isEqualTo(VkGrabberQueueJdbc.PermitOutcome.GRANTED);
    }
}
