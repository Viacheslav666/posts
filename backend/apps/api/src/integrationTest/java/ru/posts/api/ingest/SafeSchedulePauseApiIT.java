package ru.posts.api.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.posts.grabber.schedule.SafeAutoScheduleService;
import ru.posts.persistence.entity.AutomationRuleEntity;

class SafeSchedulePauseApiIT {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void start() {
        POSTGRES.start();
        DriverManagerDataSource ds =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = new JdbcTemplate(ds);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @Test
    void returnsActivePauseReasonOnlyForSafeRulesOfTheWorkspace() {
        UUID user = UUID.randomUUID();
        UUID workspace = UUID.randomUUID();
        UUID account = UUID.randomUUID();
        UUID channel = UUID.randomUUID();
        UUID plan = jdbc.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);
        jdbc.update("INSERT INTO users (id, email, name) VALUES (?, ?, 'Test')", user, user + "@example.com");
        jdbc.update(
                "INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status) VALUES (?, 'Test', ?, ?, 'trial')",
                workspace,
                user,
                plan);
        Instant until = Instant.parse("2026-12-30T08:59:00Z");
        Instant now = until.minus(Duration.ofHours(24));
        jdbc.update(
                """
                INSERT INTO social_accounts
                    (id, workspace_id, network, external_user_id, publish_paused_until, publish_pause_reason)
                VALUES (?, ?, 'vk', ?, ?, 'vk_error_29')
                """,
                account,
                workspace,
                account.toString(),
                Timestamp.from(until));
        jdbc.update(
                """
                INSERT INTO channels (id, workspace_id, social_account_id, network, external_id, type, title)
                VALUES (?, ?, ?, 'vk', ?, 'group', 'Test')
                """,
                channel,
                workspace,
                account,
                channel.toString());

        AutomationRuleEntity rule = new AutomationRuleEntity();
        rule.setWorkspaceId(workspace);
        rule.setTargetChannelId(channel);
        rule.setConfig(Map.of("schedule", Map.of("safe_auto_schedule", true)));
        SafeAutoScheduleService service = new SafeAutoScheduleService(JdbcClient.create(jdbc.getDataSource()));

        SafeAutoScheduleService.Pause pause = service.activePause(rule, now);
        assertThat(pause).isNotNull();
        assertThat(pause.until()).isEqualTo(until);
        assertThat(pause.reason())
                .isEqualTo("Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 30.12.2026 11:59");
        assertThat(service.activePause(rule, until)).isNull();

        rule.setConfig(Map.of("schedule", Map.of("safe_auto_schedule", false)));
        assertThat(service.activePause(rule, now)).isNull();

        rule.setConfig(Map.of("schedule", Map.of("safe_auto_schedule", true)));
        rule.setWorkspaceId(UUID.randomUUID());
        assertThat(service.activePause(rule, now)).isNull();

        rule.setWorkspaceId(workspace);
        jdbc.update("UPDATE social_accounts SET publish_pause_reason = 'vk_error_9' WHERE id = ?", account);
        assertThat(service.activePause(rule, now).reason()).contains("#9 «Flood control»");
        jdbc.update("UPDATE social_accounts SET publish_pause_reason = 'vk_error_14' WHERE id = ?", account);
        assertThat(service.activePause(rule, now).reason()).contains("#14 «Captcha needed»");

        UUID second = UUID.randomUUID();
        UUID free = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO social_accounts (id,workspace_id,network,external_user_id) VALUES (?,?,'vk',?)",
                second,
                workspace,
                second.toString());
        jdbc.update(
                "INSERT INTO channels (id,workspace_id,social_account_id,network,external_id,type,title,status) VALUES (?,?,?,'vk',?,'group','Free','active')",
                free,
                workspace,
                second,
                free.toString());
        var item = new ru.posts.persistence.entity.GrabberItemEntity();
        item.setWorkspaceId(workspace);
        item.setId(UUID.randomUUID());
        item.setContentHash("sample");
        var blocked = target(channel, account);
        var available = target(free, second);
        rule.setTargetChannelIds(java.util.List.of(channel, free));
        var choice = service.plan(rule, item, java.util.List.of(blocked, available), now);
        assertThat(choice.groupId()).isEqualTo(free);
        assertThat(choice.at()).isBefore(until);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
        tx.executeWithoutResult(status -> {
            var slot = service.reserve(rule, item, available, now.plusSeconds(90));
            assertThat(slot.at()).isAfterOrEqualTo(now.plusSeconds(90)).isBefore(until);
            assertThat(service.reserve(rule, item, blocked, now).at()).isAfterOrEqualTo(until);
        });
    }

    private static ru.posts.persistence.entity.ChannelEntity target(UUID id, UUID account) {
        var c = new ru.posts.persistence.entity.ChannelEntity();
        c.setId(id);
        c.setSocialAccountId(account);
        c.setStatus("active");
        return c;
    }
}
