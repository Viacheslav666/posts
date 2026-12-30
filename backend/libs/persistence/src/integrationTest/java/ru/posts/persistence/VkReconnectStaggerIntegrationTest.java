package ru.posts.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import ru.posts.persistence.jdbc.PublicationDispatchRow;
import ru.posts.persistence.jdbc.PublicationDispatcherJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;

@SpringBootTest(classes = PersistenceIntegrationTestApp.class)
@Testcontainers
class VkReconnectStaggerIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Autowired
    private VkAccountIncidentJdbc incidents;

    @Autowired
    private PublicationDispatcherJdbc dispatcherJdbc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void reconnectDoesNotReleaseOverdueWorkOrBypassMissingPhotoPermission() {
        Seed seed = seedOverduePublication("waiting_permissions", true);
        jdbcTemplate.update(
                "UPDATE publications SET error_code = 'missing_scope:photos' WHERE id = ?", seed.publicationId());
        // Overdue by 2 hours: within the 4 hour freshness window, so recovery releases it once photos are granted.
        assertThat(incidents.resumeWaitingPermissions(seed.accountId(), new String[] {"wall"}, false))
                .isZero();
        assertThat(state(seed.publicationId())).isEqualTo("waiting_permissions");
        assertThat(incidents.resumeWaitingPermissions(seed.accountId(), new String[] {"wall", "photos"}, false))
                .isOne();
        assertThat(state(seed.publicationId())).isEqualTo("pending");
        assertThat(incidents.resumeWaitingPermissions(seed.accountId(), new String[] {"wall", "photos"}, true))
                .isZero();
    }

    @Test
    void resumeWaitingPermissionsKeepsRunAtWhenAttemptsExist() {
        Seed seed = seedOverduePublication("waiting_permissions", true);
        Instant originalRunAt = runAt(seed.publicationId());

        assertThatCode(() -> incidents.resumeWaitingPermissions(seed.accountId(), new String[] {"wall"}, true))
                .doesNotThrowAnyException();

        assertThat(state(seed.publicationId())).isEqualTo("pending");
        assertThat(runAt(seed.publicationId())).isEqualTo(originalRunAt);
        Instant nextAttempt = nextAttemptAt(seed.publicationId());
        assertThat(nextAttempt).isAfter(Instant.now().plus(Duration.ofMinutes(9)));
        assertThat(attemptRunAt(seed.publicationId())).isEqualTo(originalRunAt);
        assertThat(claimedPostIds(seed.workspaceId())).doesNotContain(seed.postId());
    }

    @Test
    void staggerOverduePublicationsDoesNotRewritePartitionKey() {
        Seed seed = seedOverduePublication("pending", true);
        Instant originalRunAt = runAt(seed.publicationId());
        Instant now = Instant.now();

        int staggered = incidents.staggerOverduePublications(seed.accountId(), now, new Random(7));

        assertThat(staggered).isEqualTo(1);
        assertThat(runAt(seed.publicationId())).isEqualTo(originalRunAt);
        Instant nextAttempt = nextAttemptAt(seed.publicationId());
        assertThat(nextAttempt).isAfterOrEqualTo(now.plus(Duration.ofMinutes(10)));
        assertThat(nextAttempt)
                .isBeforeOrEqualTo(now.plus(Duration.ofMinutes(20)).plusSeconds(2));
        assertThat(attemptCount(seed.publicationId())).isEqualTo(1);
        assertThat(claimedPostIds(seed.workspaceId())).doesNotContain(seed.postId());
    }

    @Test
    void restoreChannelsAfterWallSucceedsWhenOverduePublicationsHaveAttempts() {
        Seed seed = seedOverduePublication("pending", true);
        incidents.markChannelsMissingWall(seed.accountId(), VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);
        Instant originalRunAt = runAt(seed.publicationId());

        assertThatCode(() -> incidents.restoreChannelsAfterWall(seed.accountId()))
                .doesNotThrowAnyException();

        assertThat(runAt(seed.publicationId())).isEqualTo(originalRunAt);
        assertThat(nextAttemptAt(seed.publicationId())).isAfter(Instant.now());
        assertThat(channelStatus(seed.channelId())).isEqualTo("active");
    }

    @Test
    void staggerWithoutAttemptsStillLeavesRunAtUnchanged() {
        Seed seed = seedOverduePublication("failed_retryable", false);
        Instant originalRunAt = runAt(seed.publicationId());

        incidents.staggerOverduePublications(seed.accountId(), Instant.now(), new Random(3));

        assertThat(runAt(seed.publicationId())).isEqualTo(originalRunAt);
        assertThat(nextAttemptAt(seed.publicationId())).isAfter(Instant.now());
    }

    private Seed seedOverduePublication(String state, boolean withAttempt) {
        UUID userId = UuidV7.generate();
        UUID workspaceId = UuidV7.generate();
        UUID accountId = UuidV7.generate();
        UUID channelId = UuidV7.generate();
        UUID postId = UuidV7.generate();
        UUID variantId = UuidV7.generate();
        UUID publicationId = UuidV7.generate();
        UUID planId = jdbcTemplate.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);
        Instant runAt = Instant.now().minus(Duration.ofHours(2));

        jdbcTemplate.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, ?)",
                userId,
                "vk-stagger-" + userId + "@example.com",
                "VK Stagger");
        jdbcTemplate.update(
                """
                INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status)
                VALUES (?, ?, ?, ?, 'trial')
                """,
                workspaceId,
                "VK Stagger WS",
                userId,
                planId);
        jdbcTemplate.update(
                """
                INSERT INTO social_accounts (id, workspace_id, network, external_user_id, display_name, access_token_enc)
                VALUES (?, ?, 'vk', ?, 'vk-user', E'\\\\xDEAD')
                """,
                accountId,
                workspaceId,
                "vk-" + accountId);
        jdbcTemplate.update(
                """
                INSERT INTO channels (id, workspace_id, social_account_id, network, external_id, type, title, status)
                VALUES (?, ?, ?, 'vk', ?, 'group', 'Wall Group', 'active')
                """,
                channelId,
                workspaceId,
                accountId,
                "-" + channelId.toString().replace("-", "").substring(0, 12));
        jdbcTemplate.update(
                """
                INSERT INTO posts (id, workspace_id, title, base_content, status)
                VALUES (?, ?, 'stagger', '{}'::jsonb, 'scheduled')
                """,
                postId,
                workspaceId);
        jdbcTemplate.update(
                """
                INSERT INTO post_variants (id, post_id, channel_id, network, content, options)
                VALUES (?, ?, ?, 'vk', '{}'::jsonb, '{}'::jsonb)
                """,
                variantId,
                postId,
                channelId);
        jdbcTemplate.update(
                """
                INSERT INTO publications (
                    id, workspace_id, post_id, variant_id, channel_id, network,
                    run_at, idempotency_key, state)
                VALUES (?, ?, ?, ?, ?, 'vk', ?, ?, ?)
                """,
                publicationId,
                workspaceId,
                postId,
                variantId,
                channelId,
                Timestamp.from(runAt),
                "stagger-" + publicationId,
                state);
        if (withAttempt) {
            jdbcTemplate.update(
                    """
                    INSERT INTO publication_attempts (
                        id, publication_id, publication_run_at, attempt_no, started_at, finished_at, error_code)
                    VALUES (?, ?, ?, 1, ?, ?, '1051')
                    """,
                    UuidV7.generate(),
                    publicationId,
                    Timestamp.from(runAt),
                    Timestamp.from(runAt),
                    Timestamp.from(runAt.plusSeconds(2)));
        }
        return new Seed(workspaceId, accountId, channelId, postId, publicationId);
    }

    private Instant runAt(UUID publicationId) {
        return jdbcTemplate
                .queryForObject("SELECT run_at FROM publications WHERE id = ?", Timestamp.class, publicationId)
                .toInstant();
    }

    private Instant nextAttemptAt(UUID publicationId) {
        Timestamp value = jdbcTemplate.queryForObject(
                "SELECT next_attempt_at FROM publications WHERE id = ?", Timestamp.class, publicationId);
        return value == null ? null : value.toInstant();
    }

    private Instant attemptRunAt(UUID publicationId) {
        return jdbcTemplate
                .queryForObject(
                        "SELECT publication_run_at FROM publication_attempts WHERE publication_id = ?",
                        Timestamp.class,
                        publicationId)
                .toInstant();
    }

    private int attemptCount(UUID publicationId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM publication_attempts WHERE publication_id = ?", Integer.class, publicationId);
        return count == null ? 0 : count;
    }

    private String state(UUID publicationId) {
        return jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, publicationId);
    }

    private String channelStatus(UUID channelId) {
        return jdbcTemplate.queryForObject("SELECT status FROM channels WHERE id = ?", String.class, channelId);
    }

    private List<UUID> claimedPostIds(UUID workspaceId) {
        return dispatcherJdbc.claimDue(20, Duration.ofMinutes(10), Duration.ofSeconds(5)).stream()
                .filter(row -> workspaceId.equals(row.workspaceId()))
                .map(PublicationDispatchRow::postId)
                .toList();
    }

    private record Seed(UUID workspaceId, UUID accountId, UUID channelId, UUID postId, UUID publicationId) {}
}
