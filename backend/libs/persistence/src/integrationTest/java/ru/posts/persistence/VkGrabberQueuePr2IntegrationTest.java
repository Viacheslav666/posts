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
                    grabber_safe_queue_enabled, grabber_daily_limit, timezone
                ) VALUES (?, ?, 'vk', ?, 'VK Acc', ?, ?, 'Europe/Samara')
                """,
                accId,
                wsId,
                "vk-pr2-" + accId,
                enabled,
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
}
