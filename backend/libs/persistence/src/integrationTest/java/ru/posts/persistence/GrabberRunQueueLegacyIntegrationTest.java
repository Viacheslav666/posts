package ru.posts.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;

/**
 * Legacy grabber runs were inserted as {@code running} with no lease. V38 must close them, and a
 * null lease that appears later must still be claimable so the partial unique index cannot wedge a
 * rule.
 */
@SpringBootTest(classes = PersistenceIntegrationTestApp.class)
@Testcontainers
class GrabberRunQueueLegacyIntegrationTest {

    private static final String CLOSED = "Запуск закрыт при переходе на общую очередь";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GrabberRunQueueJdbc queue;

    @Test
    void v38ClosesEveryLegacyRunningRunSoTheRuleCanStartAgain() throws Exception {
        String legacyUrl = databaseUrl("grabber_legacy");
        createDatabase("grabber_legacy");
        Flyway.configure()
                .dataSource(legacyUrl, postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("37")
                .load()
                .migrate();

        UUID workspaceId = UuidV7.generate();
        UUID singleRule = UuidV7.generate();
        UUID duplicateRule = UuidV7.generate();
        UUID onlyRun = UuidV7.generate();
        UUID olderRun = UuidV7.generate();
        UUID newerRun = UuidV7.generate();
        seedLegacyRuns(legacyUrl, workspaceId, singleRule, duplicateRule, onlyRun, olderRun, newerRun);

        Flyway.configure()
                .dataSource(legacyUrl, postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();

        try (Connection connection =
                DriverManager.getConnection(legacyUrl, postgres.getUsername(), postgres.getPassword())) {
            for (UUID runId : new UUID[] {onlyRun, olderRun, newerRun}) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT status, error_code, error_message FROM grabber_runs WHERE id = ?")) {
                    statement.setObject(1, runId);
                    try (ResultSet rows = statement.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getString("status")).isEqualTo("failed");
                        assertThat(rows.getString("error_code")).isEqualTo("grabber_superseded");
                        assertThat(rows.getString("error_message")).isEqualTo(CLOSED);
                    }
                }
            }
            try (Statement statement = connection.createStatement();
                    ResultSet open = statement.executeQuery(
                            "SELECT count(*) FROM grabber_runs WHERE status IN ('queued', 'running')")) {
                assertThat(open.next()).isTrue();
                assertThat(open.getInt(1)).isZero();
            }
            UUID fresh = UuidV7.generate();
            try (PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO grabber_runs (
                        id, rule_id, workspace_id, trigger, status, started_at, trace_id)
                    VALUES (?, ?, ?, 'manual', 'queued', now(), 'again')
                    """)) {
                statement.setObject(1, fresh);
                statement.setObject(2, singleRule);
                statement.setObject(3, workspaceId);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            UUID blocked = UuidV7.generate();
            assertThatThrownBy(() -> {
                        try (PreparedStatement statement = connection.prepareStatement(
                                """
                                INSERT INTO grabber_runs (
                                    id, rule_id, workspace_id, trigger, status, started_at, trace_id)
                                VALUES (?, ?, ?, 'manual', 'queued', now(), 'blocked')
                                """)) {
                            statement.setObject(1, blocked);
                            statement.setObject(2, singleRule);
                            statement.setObject(3, workspaceId);
                            statement.executeUpdate();
                        }
                    })
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void nullLeaseIsRepublishedClaimedAndRenewed() {
        UUID workspaceId = seedWorkspace();
        UUID channelId = seedChannel(workspaceId);
        UUID ruleId = seedRule(workspaceId, channelId);
        UUID runId = UuidV7.generate();
        jdbcTemplate.update(
                """
                INSERT INTO grabber_runs (
                    id, rule_id, workspace_id, trigger, status, started_at,
                    trace_id, attempt_no, lease_until)
                VALUES (?, ?, ?, 'manual', 'running', ?, 'legacy', 0, NULL)
                """,
                runId,
                ruleId,
                workspaceId,
                Timestamp.from(Instant.now().minus(Duration.ofHours(1))));

        GrabberRunQueueJdbc.QueuedRun blocked = queue.enqueue(ruleId, workspaceId, "manual", Instant.now());
        assertThat(blocked.existing()).isTrue();
        assertThat(blocked.runId()).isEqualTo(runId);
        Integer runs = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM grabber_runs WHERE rule_id = ?", Integer.class, ruleId);
        assertThat(runs).isEqualTo(1);

        Instant now = Instant.now();
        assertThat(queue.republishStuck(now, now)).isEqualTo(1);
        assertThat(queue.claim(runId, now, now.plus(Duration.ofMinutes(15)))).isEqualTo(1);
        assertThat(queue.claim(runId, now.plusSeconds(1), now.plus(Duration.ofMinutes(20))))
                .isEqualTo(-1);

        jdbcTemplate.update("UPDATE outbox SET published_at = now() WHERE aggregate_id = ?", runId);
        assertThat(queue.republishStuck(now.plusSeconds(2), now.plusSeconds(2))).isZero();

        Instant extended = now.plus(Duration.ofMinutes(40));
        assertThat(queue.renewLease(runId, 1, extended)).isTrue();
        assertThat(queue.renewLease(runId, 99, extended.plus(Duration.ofHours(1))))
                .isFalse();
        assertThat(queue.claim(runId, now.plus(Duration.ofMinutes(16)), now.plus(Duration.ofMinutes(31))))
                .isEqualTo(-1);
        Timestamp lease = jdbcTemplate.queryForObject(
                "SELECT lease_until FROM grabber_runs WHERE id = ?", Timestamp.class, runId);
        assertThat(lease.toInstant()).isAfter(now.plus(Duration.ofMinutes(30)));

        jdbcTemplate.update(
                """
                UPDATE grabber_runs
                SET status = 'failed', finished_at = now(), error_code = 'done', error_message = 'done'
                WHERE id = ?
                """,
                runId);
        GrabberRunQueueJdbc.QueuedRun next = queue.enqueue(ruleId, workspaceId, "manual", Instant.now());
        assertThat(next.existing()).isFalse();
        assertThat(next.runId()).isNotEqualTo(runId);
    }

    private void createDatabase(String name) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            try (ResultSet existing =
                    statement.executeQuery("SELECT 1 FROM pg_database WHERE datname = '" + name + "'")) {
                if (existing.next()) {
                    return;
                }
            }
            statement.execute("CREATE DATABASE " + name);
        }
    }

    private String databaseUrl(String name) {
        String url = postgres.getJdbcUrl();
        return url.substring(0, url.lastIndexOf('/') + 1) + name;
    }

    private void seedLegacyRuns(
            String url,
            UUID workspaceId,
            UUID singleRule,
            UUID duplicateRule,
            UUID onlyRun,
            UUID olderRun,
            UUID newerRun)
            throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword())) {
            UUID userId = UuidV7.generate();
            UUID projectId = UuidV7.generate();
            UUID channelId = UuidV7.generate();
            UUID planId;
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT id FROM plans WHERE code = 'free'")) {
                try (ResultSet rows = statement.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                    planId = rows.getObject(1, UUID.class);
                }
            }
            execute(
                    connection,
                    "INSERT INTO users (id, email, name) VALUES (?, ?, ?)",
                    userId,
                    "legacy-" + userId + "@example.com",
                    "Legacy");
            execute(
                    connection,
                    """
                    INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status)
                    VALUES (?, ?, ?, ?, 'trial')
                    """,
                    workspaceId,
                    "Legacy",
                    userId,
                    planId);
            execute(
                    connection,
                    "INSERT INTO projects (id, workspace_id, name) VALUES (?, ?, ?)",
                    projectId,
                    workspaceId,
                    "Legacy");
            execute(
                    connection,
                    """
                    INSERT INTO channels (id, workspace_id, network, external_id, type, title)
                    VALUES (?, ?, 'tg', ?, 'channel', 'Legacy')
                    """,
                    channelId,
                    workspaceId,
                    channelId.toString());
            insertRule(connection, singleRule, workspaceId, projectId, channelId, userId);
            insertRule(connection, duplicateRule, workspaceId, projectId, channelId, userId);
            insertRunning(
                    connection, onlyRun, singleRule, workspaceId, Instant.now().minus(Duration.ofHours(2)));
            insertRunning(
                    connection,
                    olderRun,
                    duplicateRule,
                    workspaceId,
                    Instant.now().minus(Duration.ofHours(3)));
            insertRunning(
                    connection,
                    newerRun,
                    duplicateRule,
                    workspaceId,
                    Instant.now().minus(Duration.ofHours(1)));
        }
    }

    private static void insertRule(
            Connection connection, UUID ruleId, UUID workspaceId, UUID projectId, UUID channelId, UUID userId)
            throws SQLException {
        execute(
                connection,
                """
                INSERT INTO automation_rules (
                    id, workspace_id, project_id, type, name, target_channel_id, status, created_by)
                VALUES (?, ?, ?, 'grabber', 'Legacy rule', ?, 'active', ?)
                """,
                ruleId,
                workspaceId,
                projectId,
                channelId,
                userId);
    }

    private static void insertRunning(Connection connection, UUID runId, UUID ruleId, UUID workspaceId, Instant started)
            throws SQLException {
        execute(
                connection,
                """
                INSERT INTO grabber_runs (
                    id, rule_id, workspace_id, trigger, status, started_at, trace_id)
                VALUES (?, ?, ?, 'manual', 'running', ?, 'legacy')
                """,
                runId,
                ruleId,
                workspaceId,
                Timestamp.from(started));
    }

    private static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.executeUpdate();
        }
    }

    private UUID seedWorkspace() {
        UUID userId = UuidV7.generate();
        UUID workspaceId = UuidV7.generate();
        UUID planId = jdbcTemplate.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);
        jdbcTemplate.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, ?)",
                userId,
                "queue-" + userId + "@example.com",
                "Queue");
        jdbcTemplate.update(
                """
                INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status)
                VALUES (?, ?, ?, ?, 'trial')
                """,
                workspaceId,
                "Queue WS",
                userId,
                planId);
        return workspaceId;
    }

    private UUID seedChannel(UUID workspaceId) {
        UUID channelId = UuidV7.generate();
        jdbcTemplate.update(
                """
                INSERT INTO channels (id, workspace_id, network, external_id, type, title)
                VALUES (?, ?, 'tg', ?, 'channel', 'Queue')
                """,
                channelId,
                workspaceId,
                channelId.toString());
        return channelId;
    }

    private UUID seedRule(UUID workspaceId, UUID channelId) {
        UUID userId = jdbcTemplate.queryForObject(
                "SELECT owner_user_id FROM workspaces WHERE id = ?", UUID.class, workspaceId);
        UUID projectId = UuidV7.generate();
        UUID ruleId = UuidV7.generate();
        jdbcTemplate.update(
                "INSERT INTO projects (id, workspace_id, name) VALUES (?, ?, ?)", projectId, workspaceId, "Queue");
        jdbcTemplate.update(
                """
                INSERT INTO automation_rules (
                    id, workspace_id, project_id, type, name, target_channel_id, status, created_by)
                VALUES (?, ?, ?, 'grabber', 'Queue rule', ?, 'active', ?)
                """,
                ruleId,
                workspaceId,
                projectId,
                channelId,
                userId);
        return ruleId;
    }
}
