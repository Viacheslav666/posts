package ru.posts.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;

@SpringBootTest(classes = PersistenceIntegrationTestApp.class)
@Testcontainers
class VkOverdueWaitingPermissionsIntegrationTest {

    private static final String[] WALL = {"wall", "photos", "video", "docs"};

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Autowired
    private VkAccountIncidentJdbc incidents;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void defaultThresholdIsFourHours() {
        assertThat(incidents.overdueWaitingPermissionsThreshold()).isEqualTo(Duration.ofHours(4));
    }

    @Test
    void recoveryReleasesFutureAndUpToFourHoursOverdueAndCancelsOlder() {
        Account account = seedAccount(true);
        UUID future = publication(account, Duration.ofHours(-2));
        UUID overdue3h59 = publication(account, Duration.ofHours(3).plusMinutes(59));
        UUID overdue4h01 = publication(account, Duration.ofHours(4).plusMinutes(1));

        var result = incidents.recoverWaitingPermissions(account.accountId(), WALL, false);

        assertThat(result.released()).isEqualTo(2);
        assertThat(result.cancelled()).isEqualTo(1);
        assertThat(state(future)).isEqualTo("pending");
        assertThat(state(overdue3h59)).isEqualTo("pending");
        assertThat(nextAttemptAt(overdue3h59)).isAfter(Instant.now().plus(Duration.ofMinutes(9)));
        assertThat(state(overdue4h01)).isEqualTo("cancelled");
        assertThat(errorCode(overdue4h01)).isEqualTo(VkAccountIncidentJdbc.OVERDUE_WAITING_PERMISSIONS_CANCELLED);
        assertThat(nextAttemptAt(overdue4h01)).isNull();
    }

    @Test
    void exactlyFourHoursOverdueIsStillReleased() {
        Account account = seedAccount(true);
        UUID edge = publication(account, Duration.ofHours(4).minusSeconds(5));

        assertThat(incidents.resumeWaitingPermissions(account.accountId(), WALL, false))
                .isOne();
        assertThat(state(edge)).isEqualTo("pending");
    }

    @Test
    void explicitConfirmationStillReleasesOlderOverdueWork() {
        Account account = seedAccount(true);
        UUID old = publication(account, Duration.ofHours(30));

        assertThat(incidents.resumeWaitingPermissions(account.accountId(), WALL, true))
                .isOne();
        assertThat(state(old)).isEqualTo("pending");
    }

    @Test
    void recoveryOfOneAccountDoesNotTouchAnotherAccount() {
        Account paused = seedAccount(false);
        Account recovering = seedAccount(true);
        UUID pausedOld = publication(paused, Duration.ofHours(6));
        UUID pausedFresh = publication(paused, Duration.ofHours(1));
        UUID recoveringOld = publication(recovering, Duration.ofHours(6));

        var result = incidents.recoverWaitingPermissions(recovering.accountId(), WALL, false);

        assertThat(result.cancelled()).isEqualTo(1);
        assertThat(state(recoveringOld)).isEqualTo("cancelled");
        assertThat(state(pausedOld)).isEqualTo("waiting_permissions");
        assertThat(state(pausedFresh)).isEqualTo("waiting_permissions");
    }

    @Test
    void scheduledCancelRemovesOnlyWorkOlderThanFourHoursPerAccount() {
        Account unrecovered = seedAccount(false);
        UUID old = publication(unrecovered, Duration.ofHours(4).plusMinutes(1));
        UUID recent = publication(unrecovered, Duration.ofHours(3).plusMinutes(59));
        UUID future = publication(unrecovered, Duration.ofHours(-1));
        Instant now = Instant.now();

        assertThat(incidents.accountsWithExpiredWaitingPermissions(now)).contains(unrecovered.accountId());
        assertThat(incidents.cancelExpiredWaitingPermissions(unrecovered.accountId(), now))
                .isEqualTo(1);

        assertThat(state(old)).isEqualTo("cancelled");
        assertThat(errorCode(old)).isEqualTo("overdue_waiting_permissions_cancelled");
        assertThat(state(recent)).isEqualTo("waiting_permissions");
        assertThat(state(future)).isEqualTo("waiting_permissions");
        assertThat(incidents.accountsWithExpiredWaitingPermissions(now)).doesNotContain(unrecovered.accountId());
    }

    @Test
    void cancelledPublicationRollsPostStatusUpFromOtherPublications() {
        Account account = seedAccount(true);
        UUID old = publication(account, Duration.ofHours(5));
        UUID postId = jdbcTemplate.queryForObject("SELECT post_id FROM publications WHERE id = ?", UUID.class, old);
        jdbcTemplate.update("UPDATE posts SET status = 'queued' WHERE id = ?", postId);
        // second publication of the same post already succeeded
        jdbcTemplate.update(
                """
                INSERT INTO publications (id, workspace_id, post_id, variant_id, channel_id, network, run_at, idempotency_key, state)
                SELECT ?, workspace_id, post_id, variant_id, channel_id, 'vk', run_at + interval '1 minute', idempotency_key || '-b', 'succeeded'
                FROM publications WHERE id = ?
                """,
                UuidV7.generate(),
                old);

        incidents.cancelExpiredWaitingPermissions(account.accountId(), Instant.now());

        assertThat(state(old)).isEqualTo("cancelled");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM posts WHERE id = ?", String.class, postId))
                .isEqualTo("published");
    }

    private record Account(UUID workspaceId, UUID accountId, UUID channelId) {}

    private Account seedAccount(boolean recovered) {
        UUID userId = UuidV7.generate();
        UUID workspaceId = UuidV7.generate();
        UUID accountId = UuidV7.generate();
        UUID channelId = UuidV7.generate();
        UUID planId = jdbcTemplate.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);
        jdbcTemplate.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, ?)",
                userId,
                "vk-overdue-" + userId + "@example.com",
                "VK Overdue");
        jdbcTemplate.update(
                "INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status) VALUES (?, ?, ?, ?, 'trial')",
                workspaceId,
                "VK Overdue WS",
                userId,
                planId);
        jdbcTemplate.update(
                """
                INSERT INTO social_accounts (id, workspace_id, network, external_user_id, display_name, access_token_enc, publishing_paused)
                VALUES (?, ?, 'vk', ?, 'vk-user', E'\\\\xDEAD', ?)
                """,
                accountId,
                workspaceId,
                "vk-" + accountId,
                !recovered);
        jdbcTemplate.update(
                """
                INSERT INTO channels (id, workspace_id, social_account_id, network, external_id, type, title, status)
                VALUES (?, ?, ?, 'vk', ?, 'group', 'Wall Group', 'active')
                """,
                channelId,
                workspaceId,
                accountId,
                "-" + channelId.toString().replace("-", "").substring(0, 12));
        return new Account(workspaceId, accountId, channelId);
    }

    /** {@code overdueBy} positive means scheduled in the past. */
    private UUID publication(Account account, Duration overdueBy) {
        UUID postId = UuidV7.generate();
        UUID variantId = UuidV7.generate();
        UUID publicationId = UuidV7.generate();
        Instant runAt = Instant.now().minus(overdueBy);
        jdbcTemplate.update(
                "INSERT INTO posts (id, workspace_id, title, base_content, status, scheduled_at) VALUES (?, ?, 'overdue', '{}'::jsonb, 'queued', ?)",
                postId,
                account.workspaceId(),
                Timestamp.from(runAt));
        jdbcTemplate.update(
                "INSERT INTO post_variants (id, post_id, channel_id, network, content, options) VALUES (?, ?, ?, 'vk', '{}'::jsonb, '{}'::jsonb)",
                variantId,
                postId,
                account.channelId());
        jdbcTemplate.update(
                """
                INSERT INTO publications (id, workspace_id, post_id, variant_id, channel_id, network, run_at, idempotency_key, state, error_code)
                VALUES (?, ?, ?, ?, ?, 'vk', ?, ?, 'waiting_permissions', 'missing_required_scopes')
                """,
                publicationId,
                account.workspaceId(),
                postId,
                variantId,
                account.channelId(),
                Timestamp.from(runAt),
                "overdue-" + publicationId);
        return publicationId;
    }

    private String state(UUID publicationId) {
        return jdbcTemplate.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, publicationId);
    }

    private String errorCode(UUID publicationId) {
        return jdbcTemplate.queryForObject(
                "SELECT error_code FROM publications WHERE id = ?", String.class, publicationId);
    }

    private Instant nextAttemptAt(UUID publicationId) {
        Timestamp ts = jdbcTemplate.queryForObject(
                "SELECT next_attempt_at FROM publications WHERE id = ?", Timestamp.class, publicationId);
        return ts == null ? null : ts.toInstant();
    }
}
