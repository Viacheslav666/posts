package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.posts.persistence.jdbc.PublicationClaim;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.config.PublisherProperties;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.api.SocialApiException;

class SafeScheduleFuseIT {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    private static JdbcTemplate jdbc;
    private SafeScheduleFuse fuse;
    private UUID workspace;
    private UUID account;
    private UUID channel;
    private UUID otherGroup;
    private UUID otherAccountChannel;
    private UUID rule;
    private Instant now;

    private record Pub(UUID id, UUID post, UUID channel, Instant runAt, String source) {}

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

    @BeforeEach
    void setUp() {
        now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        fuse = new SafeScheduleFuse(JdbcClient.create(jdbc.getDataSource()));
        UUID user = UUID.randomUUID();
        workspace = UUID.randomUUID();
        UUID plan = jdbc.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);
        jdbc.update("INSERT INTO users (id, email, name) VALUES (?, ?, 'Test')", user, "fuse-" + user + "@example.com");
        jdbc.update(
                "INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status) VALUES (?, 'Test', ?, ?, 'trial')",
                workspace,
                user,
                plan);
        account = seedAccount();
        channel = seedChannel(account);
        otherGroup = seedChannel(account);
        otherAccountChannel = seedChannel(seedAccount());
        UUID project = UUID.randomUUID();
        jdbc.update("INSERT INTO projects (id, workspace_id, name) VALUES (?, ?, 'Test')", project, workspace);
        rule = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO automation_rules
                    (id, workspace_id, project_id, type, name, target_channel_id, status, created_by, config)
                VALUES (?, ?, ?, 'grabber', 'Test', ?, 'active', ?,
                        '{"schedule":{"safe_auto_schedule":true}}'::jsonb)
                """,
                rule,
                workspace,
                project,
                channel,
                user);
    }

    @Test
    void error29PausesOnlyItsAccountFor24HoursAndShiftsQueue() {
        Pub failed = pub(channel, "grabber", "in_progress", now);
        Pub next = pub(otherGroup, "grabber", "pending", now.plusSeconds(216));
        Pub later = pub(channel, "rss", "failed_retryable", now.plusSeconds(432));
        Pub manual = pub(channel, "manual", "pending", now.plusSeconds(60));
        Pub foreign = pub(otherAccountChannel, "grabber", "pending", now.plusSeconds(216));

        SafeScheduleFuse.Result result = trip(failed, "29", now);

        Instant until = now.plus(Duration.ofHours(24));
        assertThat(result.pausedUntil()).isEqualTo(until);
        assertThat(result.shifted()).isEqualTo(2);
        assertThat(accountUntil()).isEqualTo(until);
        assertThat(accountReason()).isEqualTo("vk_error_29");
        assertThat(state(failed)).isEqualTo("failed_retryable");
        assertThat(nextAt(failed)).isEqualTo(until);
        assertThat(jdbc.queryForObject("SELECT error_code FROM publications WHERE id = ?", String.class, failed.id()))
                .isEqualTo("safe_schedule_pause_vk_29");
        assertThat(nextAt(next)).isEqualTo(until.plusSeconds(216));
        assertThat(nextAt(later)).isEqualTo(until.plusSeconds(432));
        assertThat(nextAt(manual)).isNull();
        assertThat(nextAt(foreign)).isNull();

        assertThat(fuse.rateLimitPauseUntil(otherGroup, until.minusSeconds(1))).contains(until);
        assertThat(fuse.rateLimitPauseUntil(otherGroup, until)).isEmpty();
        assertThat(fuse.rateLimitPauseUntil(otherAccountChannel, now)).isEmpty();
        assertThat(fuse.retryAgeBase(channel, now, until.plusSeconds(5))).isEqualTo(until);
    }

    @Test
    void errors9And14StillPauseFor20To30Minutes() {
        for (String code : List.of("9", "14")) {
            jdbc.update(
                    "UPDATE social_accounts SET publish_paused_until = NULL, publish_pause_reason = NULL WHERE id = ?",
                    account);
            Pub failed = pub(channel, "grabber", "in_progress", now);
            SafeScheduleFuse.Result result = trip(failed, code, now);
            assertThat(Duration.between(now, result.pausedUntil()))
                    .isBetween(Duration.ofMinutes(20), Duration.ofMinutes(30));
            assertThat(accountReason()).isEqualTo("vk_error_" + code);
            assertThat(accountUntil()).isEqualTo(result.pausedUntil());
            assertThat(fuse.activePause(channel, now)).contains(new SafeScheduleFuse.Pause(result.pausedUntil(), code));
            assertThat(fuse.activePause(otherGroup, now)).isPresent();
            assertThat(fuse.activePause(channel, result.pausedUntil())).isEmpty();
            assertThat(fuse.retryAgeBase(channel, now.minusSeconds(10), now)).isEqualTo(now.minusSeconds(10));
        }
        assertThat(SafeScheduleFuse.isFuseError("6")).isFalse();
        assertThat(SafeScheduleFuse.isFuseError(null)).isFalse();
    }

    @Test
    void overlappingErrorsKeepTheLongestPauseAndItsReason() {
        Pub first = pub(channel, "grabber", "in_progress", now);
        Pub queued = pub(otherGroup, "grabber", "pending", now.plusSeconds(216));
        trip(first, "9", now);
        trip(pub(channel, "grabber", "in_progress", now), "29", now);
        Instant until = now.plus(Duration.ofHours(24));
        assertThat(accountUntil()).isEqualTo(until);
        assertThat(accountReason()).isEqualTo("vk_error_29");
        Instant queuedBefore = nextAt(queued);

        Pub captcha = pub(otherGroup, "grabber", "in_progress", now);
        assertThat(trip(captcha, "14", now.plusSeconds(5)).pausedUntil()).isEqualTo(until);
        assertThat(nextAt(captcha)).isEqualTo(until);
        assertThat(accountReason()).isEqualTo("vk_error_29");

        trip(pub(otherGroup, "grabber", "in_progress", now), "29", now.plusSeconds(10));
        assertThat(accountUntil()).isEqualTo(until.plusSeconds(10));
        assertThat(nextAt(queued)).isEqualTo(queuedBefore.plusSeconds(10));

        // After the long pause expires, the short pauses work as before.
        Instant after = until.plusSeconds(20);
        SafeScheduleFuse.Result shortPause = trip(pub(channel, "grabber", "in_progress", after), "9", after);
        assertThat(Duration.between(after, shortPause.pausedUntil()))
                .isBetween(Duration.ofMinutes(20), Duration.ofMinutes(30));
        assertThat(accountReason()).isEqualTo("vk_error_9");
    }

    @Test
    @SuppressWarnings("unchecked")
    void publisherTripsFuseOnlyForActualVkErrorsInSafeMode() throws Exception {
        Map<Class<?>, Object> deps = new HashMap<>();
        PublicationProcessor processor = processor(deps);
        PublicationLifecycleJdbc lifecycle = (PublicationLifecycleJdbc) deps.get(PublicationLifecycleJdbc.class);

        Pub local = pub(channel, "grabber", "in_progress", now);
        fail(
                processor,
                local,
                new SocialApiException(
                        ErrorClass.RATE_LIMITED,
                        "VK rate limit",
                        429,
                        Duration.ofMinutes(1),
                        null,
                        "29",
                        "wall.post",
                        null,
                        "local_rate_limited"));
        assertThat(accountUntil()).isNull();
        verify(lifecycle)
                .deferWithoutAttempt(eq(local.id()), any(), any(), eq("rate_limited"), eq("waiting for rate limiter"));

        Pub manual = pub(channel, "manual", "in_progress", now);
        Instant before = Instant.now();
        fail(processor, manual, rateLimit29());
        assertThat(accountUntil()).isNull();
        var retry = org.mockito.ArgumentCaptor.forClass(Instant.class);
        verify(lifecycle)
                .markFailedRetryable(eq(manual.id()), any(), retry.capture(), eq("rate_limited"), any(), any());
        assertThat(retry.getValue()).isAfterOrEqualTo(before.plus(Duration.ofHours(1)));
        assertThat(retry.getValue())
                .isBefore(Instant.now().plus(Duration.ofHours(1)).plusSeconds(1));

        Pub safe = pub(channel, "grabber", "in_progress", now);
        before = Instant.now();
        fail(processor, safe, rateLimit29());
        assertThat(accountReason()).isEqualTo("vk_error_29");
        assertThat(accountUntil())
                .isAfterOrEqualTo(before.plus(Duration.ofHours(24)).minusSeconds(1));
        assertThat(state(safe)).isEqualTo("failed_retryable");

        // A publication already dispatched before the pause is deferred without contacting VK.
        clearInvocations(lifecycle, deps.get(SocialAdapter.class), deps.get(ChannelAccessResolver.class));
        Pub dispatched = pub(otherGroup, "grabber", "queued", now);
        Method handle =
                PublicationProcessor.class.getDeclaredMethod("handleClaim", PublicationClaim.class, Instant.class);
        handle.setAccessible(true);
        assertThat((Boolean) handle.invoke(processor, claim(dispatched), Instant.now()))
                .isTrue();
        verify(lifecycle)
                .deferWithoutAttempt(eq(dispatched.id()), any(), any(), eq("safe_schedule_pause_vk_29"), anyString());
        verifyNoInteractions(deps.get(SocialAdapter.class), deps.get(ChannelAccessResolver.class));

        // Once paused time has ended, a transient error still gets a retry.
        Instant oldRun = now.minus(Duration.ofHours(25));
        ensurePartition(oldRun);
        jdbc.update(
                "UPDATE social_accounts SET publish_paused_until = ? WHERE id = ?",
                Timestamp.from(now.minus(Duration.ofHours(1))),
                account);
        Pub resumed = pub(channel, "grabber", "in_progress", oldRun);
        clearInvocations(lifecycle);
        fail(
                processor,
                resumed,
                new SocialApiException(
                        ErrorClass.RETRYABLE,
                        "Internal server error",
                        null,
                        null,
                        null,
                        "10",
                        "wall.post",
                        null,
                        "retryable"));
        verify(lifecycle).markFailedRetryable(eq(resumed.id()), any(), any(), eq("retryable"), any(), any());
        verify(lifecycle, never()).markFailedPermanent(any(), any(), any(), any(), any());
    }

    private SocialApiException rateLimit29() {
        return new SocialApiException(
                ErrorClass.RATE_LIMITED,
                "Rate limit reached",
                null,
                Duration.ofHours(1),
                null,
                "29",
                "wall.post",
                null,
                "rate_limited");
    }

    @SuppressWarnings("unchecked")
    private PublicationProcessor processor(Map<Class<?>, Object> deps) throws Exception {
        SocialAdapter adapter = mock(SocialAdapter.class);
        when(adapter.classifyError(any())).thenAnswer(inv -> ((SocialApiException) inv.getArgument(0)).errorClass());
        deps.put(SocialAdapter.class, adapter);
        deps.put(ObjectMapper.class, new ObjectMapper());
        deps.put(PublisherProperties.class, new PublisherProperties());
        deps.put(List.class, List.of());
        TransactionTemplate tx = mock(TransactionTemplate.class);
        doAnswer(inv -> {
                    ((Consumer<org.springframework.transaction.TransactionStatus>) inv.getArgument(0)).accept(null);
                    return null;
                })
                .when(tx)
                .executeWithoutResult(any());
        deps.put(TransactionTemplate.class, tx);
        Constructor<?> ctor = PublicationProcessor.class.getDeclaredConstructors()[0];
        Class<?>[] types = ctor.getParameterTypes();
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            args[i] = deps.computeIfAbsent(types[i], type -> mock(type));
        }
        PublicationProcessor processor = (PublicationProcessor) ctor.newInstance(args);
        ReflectionTestUtils.setField(processor, "safeScheduleFuse", fuse);
        return processor;
    }

    private void fail(PublicationProcessor processor, Pub pub, Exception ex) throws Exception {
        Method method = PublicationProcessor.class.getDeclaredMethod(
                "handleFailure",
                PublicationClaim.class,
                Instant.class,
                Exception.class,
                ru.posts.social.api.ChannelContext.class);
        method.setAccessible(true);
        var context = mock(ru.posts.social.api.ChannelContext.class);
        when(context.socialAccountId()).thenReturn(account);
        method.invoke(processor, claim(pub), Instant.now(), ex, context);
    }

    private PublicationClaim claim(Pub pub) {
        PublicationClaim claim = mock(PublicationClaim.class);
        when(claim.id()).thenReturn(pub.id());
        when(claim.runAt()).thenReturn(pub.runAt());
        when(claim.postId()).thenReturn(pub.post());
        when(claim.channelId()).thenReturn(pub.channel());
        when(claim.workspaceId()).thenReturn(workspace);
        when(claim.network()).thenReturn("vk");
        when(claim.source()).thenReturn(pub.source());
        when(claim.attempts()).thenReturn(1);
        when(claim.contentKind()).thenReturn("post");
        return claim;
    }

    private SafeScheduleFuse.Result trip(Pub pub, String code, Instant at) {
        return fuse.trip(pub.id(), pub.runAt(), pub.channel(), code, at);
    }

    private UUID seedAccount() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO social_accounts (id, workspace_id, network, external_user_id) VALUES (?, ?, 'vk', ?)",
                id,
                workspace,
                id.toString());
        return id;
    }

    private UUID seedChannel(UUID accountId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO channels (id, workspace_id, social_account_id, network, external_id, type, title)
                VALUES (?, ?, ?, 'vk', ?, 'group', 'Test')
                """,
                id,
                workspace,
                accountId,
                id.toString());
        return id;
    }

    private Pub pub(UUID channelId, String source, String state, Instant runAt) {
        ensurePartition(runAt);
        UUID post = UUID.randomUUID();
        UUID variant = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO posts (id, workspace_id, title, base_content, status, source_type, source_ref)
                VALUES (?, ?, 'Test', '{"text":"test"}'::jsonb, 'scheduled', ?, ?::jsonb)
                """,
                post,
                workspace,
                source,
                "{\"ruleId\":\"" + rule + "\"}");
        jdbc.update(
                "INSERT INTO post_variants (id, post_id, channel_id, network) VALUES (?, ?, ?, 'vk')",
                variant,
                post,
                channelId);
        jdbc.update(
                """
                INSERT INTO publications
                    (id, workspace_id, post_id, variant_id, channel_id, network, run_at, idempotency_key, state)
                VALUES (?, ?, ?, ?, ?, 'vk', ?, ?, ?)
                """,
                id,
                workspace,
                post,
                variant,
                channelId,
                Timestamp.from(runAt),
                id.toString(),
                state);
        return new Pub(id, post, channelId, runAt, source);
    }

    private void ensurePartition(Instant at) {
        YearMonth month = YearMonth.from(at.atOffset(ZoneOffset.UTC));
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS publications_" + month.toString().replace("-", "_")
                        + " PARTITION OF publications FOR VALUES FROM ('"
                        + month.atDay(1)
                        + " 00:00:00+00') TO ('"
                        + month.plusMonths(1).atDay(1)
                        + " 00:00:00+00')");
    }

    private Instant accountUntil() {
        Timestamp ts = jdbc.queryForObject(
                "SELECT publish_paused_until FROM social_accounts WHERE id = ?", Timestamp.class, account);
        return ts == null ? null : ts.toInstant();
    }

    private String accountReason() {
        return jdbc.queryForObject(
                "SELECT publish_pause_reason FROM social_accounts WHERE id = ?", String.class, account);
    }

    private Instant nextAt(Pub pub) {
        Timestamp ts =
                jdbc.queryForObject("SELECT next_attempt_at FROM publications WHERE id = ?", Timestamp.class, pub.id());
        return ts == null ? null : ts.toInstant();
    }

    private String state(Pub pub) {
        return jdbc.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, pub.id());
    }
}
