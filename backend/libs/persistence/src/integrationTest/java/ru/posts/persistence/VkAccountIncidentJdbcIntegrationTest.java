package ru.posts.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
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
class VkAccountIncidentJdbcIntegrationTest {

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
    void auditKeepsAbsentEmptyAndPersonalOnlyDistinct() {
        UUID account = seedAccountWithChannel();
        UUID workspace =
                jdbcTemplate.queryForObject("SELECT workspace_id FROM social_accounts WHERE id=?", UUID.class, account);
        for (String[] returned : new String[][] {null, {}, {"vkid.personal_info"}}) {
            incidents.recordRefresh(
                    workspace,
                    account,
                    1,
                    2,
                    "groups wall",
                    returned,
                    new String[] {"wall"},
                    new String[0],
                    "B",
                    false,
                    true);
        }
        assertThat(jdbcTemplate.queryForList(
                        "SELECT diff->>'returned' FROM audit_log WHERE entity_id=? AND diff->>'lastKnown'='wall'",
                        String.class,
                        account))
                .containsExactlyInAnyOrder(null, "", "vkid.personal_info");
    }

    @Test
    void onlyCurrentGrantCanPauseWithoutRewritingGroupMembership() {
        UUID accountId = seedAccountWithChannel();
        UUID channelId = channelId(accountId);
        jdbcTemplate.update("UPDATE social_accounts SET token_version = 11 WHERE id = ?", accountId);
        assertThat(incidents.markAccountMissingRequiredScopes(channelId, accountId, 10, "old"))
                .isZero();
        assertThat(incidents.markAccountMissingRequiredScopes(channelId, UUID.randomUUID(), 11, "other"))
                .isZero();
        assertThat(incidents.markAccountMissingRequiredScopes(channelId, accountId, 11, "wall"))
                .isOne();
        assertThat(incidents.markAccountMissingRequiredScopes(channelId, accountId, 11, "repeat"))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT publishing_paused FROM social_accounts WHERE id = ?", Boolean.class, accountId))
                .isTrue();
        assertThat(channelStatus(channelId)).isEqualTo("active");
    }

    @Test
    void refreshPathMissingWallReasonRestoresChannelsToActive() {
        UUID accountId = seedAccountWithChannel();
        UUID channelId = channelId(accountId);

        int marked = incidents.markChannelsMissingWall(accountId, VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);
        assertThat(marked).isEqualTo(1);
        assertThat(channelStatus(channelId)).isEqualTo("no_permissions");
        assertThat(channelReason(channelId)).isEqualTo(VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);

        int restored = incidents.restoreChannelsAfterWall(accountId);

        assertThat(restored).isEqualTo(1);
        assertThat(channelStatus(channelId)).isEqualTo("active");
        assertThat(channelReason(channelId)).isNull();
    }

    @Test
    void legacyRefreshEnglishReasonAlsoRestoresChannelsToActive() {
        UUID accountId = seedAccountWithChannel();
        UUID channelId = channelId(accountId);

        incidents.markChannelsMissingWall(accountId, VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REFRESH_REASON);
        assertThat(channelStatus(channelId)).isEqualTo("no_permissions");

        int restored = incidents.restoreChannelsAfterWall(accountId);

        assertThat(restored).isEqualTo(1);
        assertThat(channelStatus(channelId)).isEqualTo("active");
        assertThat(channelReason(channelId)).isNull();
    }

    @Test
    void unrelatedNoPermissionsReasonIsLeftUnchanged() {
        UUID accountId = seedAccountWithChannel();
        UUID channelId = channelId(accountId);
        incidents.markChannelsMissingWall(accountId, "community access revoked");

        int restored = incidents.restoreChannelsAfterWall(accountId);

        assertThat(restored).isZero();
        assertThat(channelStatus(channelId)).isEqualTo("no_permissions");
        assertThat(channelReason(channelId)).isEqualTo("community access revoked");
    }

    private UUID seedAccountWithChannel() {
        UUID userId = UuidV7.generate();
        UUID workspaceId = UuidV7.generate();
        UUID accountId = UuidV7.generate();
        UUID channelId = UuidV7.generate();
        UUID planId = jdbcTemplate.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);

        jdbcTemplate.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, ?)",
                userId,
                "vk-incident-" + userId + "@example.com",
                "VK Incident");
        jdbcTemplate.update(
                """
                INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status)
                VALUES (?, ?, ?, ?, 'trial')
                """,
                workspaceId,
                "VK Incident WS",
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
        return accountId;
    }

    private UUID channelId(UUID accountId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM channels WHERE social_account_id = ?", UUID.class, accountId);
    }

    private String channelStatus(UUID channelId) {
        return jdbcTemplate.queryForObject("SELECT status FROM channels WHERE id = ?", String.class, channelId);
    }

    private String channelReason(UUID channelId) {
        Map<String, Object> row =
                jdbcTemplate.queryForMap("SELECT status_reason FROM channels WHERE id = ?", channelId);
        Object reason = row.get("status_reason");
        return reason == null ? null : reason.toString();
    }
}
