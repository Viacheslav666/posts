package ru.posts.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import ru.posts.persistence.jdbc.AutomationRuleClaimJdbc;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;

@SpringBootTest(classes = PersistenceIntegrationTestApp.class)
@Testcontainers
class GrabberRateLimitPauseClaimIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AutomationRuleClaimJdbc claimJdbc;

    @Autowired
    private GrabberRunQueueJdbc queue;

    @Test
    void pausedRuleIsNotClaimedAndExpiredPauseResumes() {
        UUID workspaceId = seedWorkspace();
        UUID channelId = seedChannel(workspaceId);
        UUID pausedRule = seedRule(workspaceId, channelId, Instant.now().minusSeconds(30));
        UUID dueRule = seedRule(workspaceId, channelId, Instant.now().minusSeconds(30));
        Instant pausedUntil = Instant.now().plus(Duration.ofHours(1));
        jdbcTemplate.update(
                """
                UPDATE automation_rules
                SET rate_limit_paused_until = ?, rate_limit_pause_reason = ?
                WHERE id = ?
                """,
                java.sql.Timestamp.from(pausedUntil),
                "Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 2026-12-25 18:10",
                pausedRule);

        Instant now = Instant.now();
        List<AutomationRuleClaimJdbc.DueAutomationRule> claimed =
                claimJdbc.claimDue(10, now, now.plus(Duration.ofMinutes(15)));
        assertThat(claimed)
                .extracting(AutomationRuleClaimJdbc.DueAutomationRule::ruleId)
                .contains(dueRule);
        assertThat(claimed)
                .extracting(AutomationRuleClaimJdbc.DueAutomationRule::ruleId)
                .doesNotContain(pausedRule);

        jdbcTemplate.update(
                "UPDATE automation_rules SET rate_limit_paused_until = ?, next_run_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minusSeconds(5)),
                java.sql.Timestamp.from(now.minusSeconds(5)),
                pausedRule);
        int cleared = queue.clearExpiredRateLimitPauses(Instant.now());
        assertThat(cleared).isGreaterThanOrEqualTo(1);
        java.sql.Timestamp resumedUntil = jdbcTemplate.queryForObject(
                "SELECT rate_limit_paused_until FROM automation_rules WHERE id = ?",
                java.sql.Timestamp.class,
                pausedRule);
        assertThat(resumedUntil).isNull();

        List<AutomationRuleClaimJdbc.DueAutomationRule> afterResume =
                claimJdbc.claimDue(10, Instant.now(), Instant.now().plus(Duration.ofMinutes(15)));
        assertThat(afterResume)
                .extracting(AutomationRuleClaimJdbc.DueAutomationRule::ruleId)
                .contains(pausedRule);
    }

    private UUID seedWorkspace() {
        UUID userId = UuidV7.generate();
        UUID workspaceId = UuidV7.generate();
        UUID planId = jdbcTemplate.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);
        jdbcTemplate.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, ?)",
                userId,
                "pause-" + userId + "@example.com",
                "Pause");
        jdbcTemplate.update(
                """
                INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status)
                VALUES (?, ?, ?, ?, 'trial')
                """,
                workspaceId,
                "Pause WS",
                userId,
                planId);
        return workspaceId;
    }

    private UUID seedChannel(UUID workspaceId) {
        UUID channelId = UuidV7.generate();
        jdbcTemplate.update(
                """
                INSERT INTO channels (id, workspace_id, network, external_id, type, title)
                VALUES (?, ?, 'vk', ?, 'group', 'Pause')
                """,
                channelId,
                workspaceId,
                channelId.toString());
        return channelId;
    }

    private UUID seedRule(UUID workspaceId, UUID channelId, Instant nextRunAt) {
        UUID userId = jdbcTemplate.queryForObject(
                "SELECT owner_user_id FROM workspaces WHERE id = ?", UUID.class, workspaceId);
        UUID projectId = UuidV7.generate();
        UUID ruleId = UuidV7.generate();
        jdbcTemplate.update(
                "INSERT INTO projects (id, workspace_id, name) VALUES (?, ?, ?)", projectId, workspaceId, "Pause");
        jdbcTemplate.update(
                """
                INSERT INTO automation_rules (
                    id, workspace_id, project_id, type, name, target_channel_id, status, created_by, next_run_at)
                VALUES (?, ?, ?, 'grabber', 'Pause rule', ?, 'active', ?, ?)
                """,
                ruleId,
                workspaceId,
                projectId,
                channelId,
                userId,
                java.sql.Timestamp.from(nextRunAt));
        return ruleId;
    }
}
