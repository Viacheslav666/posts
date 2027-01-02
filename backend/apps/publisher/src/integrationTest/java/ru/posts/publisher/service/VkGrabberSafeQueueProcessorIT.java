package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.timelimiter.TimeLimiter;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.jdbc.MediaAssetLoadJdbc;
import ru.posts.persistence.jdbc.OutboxJdbc;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.jdbc.RemotePostRegistryJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.config.PublisherProperties;
import ru.posts.publisher.media.MediaPublishSupport;
import ru.posts.publisher.metrics.PublicationMetrics;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.ratelimit.VkAccountPublishLimiter;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.PublishReconciliation;
import ru.posts.social.api.PublishResult;
import ru.posts.social.api.SocialAdapter;

/**
 * End-to-end PublicationProcessor integration tests for PR-1 VK grabber safe queue with real
 * PostgreSQL (Testcontainers), controllable clock, deterministic RNG, and simulated VK endpoint
 * recording actual call times and created post counts.
 */
class VkGrabberSafeQueueProcessorIT {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    private static JdbcTemplate jdbc;
    private static JdbcClient jdbcClient;
    private static TransactionTemplate txTemplate;
    private static VkGrabberQueueJdbc queueJdbc;
    private static PublicationLifecycleJdbc lifecycleJdbc;

    private MutableClock clock;
    private List<Instant> vkCallTimes;
    private AtomicInteger vkCreatedCount;
    private SocialAdapter fakeSocial;
    private ChannelAccessResolver channelResolver;
    private PublicationProcessor processor;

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
        jdbcClient = JdbcClient.create(ds);
        txTemplate = new TransactionTemplate(new DataSourceTransactionManager(ds));
        queueJdbc = new VkGrabberQueueJdbc(jdbcClient);
        lifecycleJdbc = new PublicationLifecycleJdbc(jdbcClient);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.now().truncatedTo(ChronoUnit.SECONDS));
        vkCallTimes = new ArrayList<>();
        vkCreatedCount = new AtomicInteger();

        fakeSocial = mock(SocialAdapter.class);
        when(fakeSocial.publish(any(), any(), anyString())).thenAnswer(inv -> {
            vkCallTimes.add(clock.instant());
            int n = vkCreatedCount.incrementAndGet();
            return new PublishResult("-100_" + n, "https://vk.com/wall-100_" + n);
        });
        when(fakeSocial.publishStory(any(), any(), anyString())).thenAnswer(inv -> {
            int n = vkCreatedCount.incrementAndGet();
            return new PublishResult("story_" + n, null);
        });
        when(fakeSocial.classifyError(any())).thenReturn(ErrorClass.RETRYABLE);
        when(fakeSocial.reconcile(any(), anyString(), any())).thenReturn(PublishReconciliation.notFound());

        channelResolver = mock(ChannelAccessResolver.class);
        when(channelResolver.rateLimitKey(any())).thenAnswer(inv -> "acc-" + inv.getArgument(0));
        when(channelResolver.publishGate(any())).thenReturn(null);

        SocialRateLimiter rateLimiter = mock(SocialRateLimiter.class);
        when(rateLimiter.tryAcquire(anyString(), anyString(), any())).thenReturn(RateLimitDecision.allow());

        MediaPublishSupport mediaSupport = mock(MediaPublishSupport.class);
        when(mediaSupport.withOptionsMeta(any(), any())).thenAnswer(inv -> inv.getArgument(1));
        when(mediaSupport.enrichDetailed(any(), any(), any(), any(), any(Boolean.class), any()))
                .thenAnswer(inv -> new MediaPublishSupport.EnrichResult(inv.getArgument(1), false));

        PublisherProperties props = new PublisherProperties();
        props.setNetwork("vk");
        props.setPodName("it-pod-1");

        // Redis is NULL here (simulating Redis unavailable): PostgreSQL guard must still hold!
        VkAccountPublishLimiter redisDownLimiter = new VkAccountPublishLimiter(null, Duration.ZERO, 0);

        processor = new PublicationProcessor(
                lifecycleJdbc,
                new OutboxJdbc(jdbcClient),
                new RemotePostRegistryJdbc(jdbcClient),
                new MediaAssetLoadJdbc(jdbcClient),
                mock(ScheduledActionsFactory.class),
                fakeSocial,
                rateLimiter,
                CircuitBreaker.ofDefaults("it-cb"),
                TimeLimiter.of(Duration.ofSeconds(5)),
                Bulkhead.ofDefaults("it-bh"),
                Executors.newCachedThreadPool(),
                txTemplate,
                props,
                mock(PublicationMetrics.class),
                List.of(),
                mediaSupport,
                channelResolver,
                new ObjectMapper(),
                redisDownLimiter,
                new VkAccountIncidentJdbc(jdbcClient));
        processor.setVkGrabberQueueJdbc(queueJdbc);
        processor.setClock(clock);
        processor.setSafeQueueRandom(new Random(42L));
    }

    @Test
    void thirtyGrabberDeliveriesPublishWithActualGaps180To300SecondsEvenWithRedisDown() {
        Seed seed = seedAccount(true, 400);
        bindChannel(seed, "vk");
        Instant base = clock.instant();

        List<PubRef> pubs = new ArrayList<>();
        List<VkGrabberQueueJdbc.DeliveryRef> refs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            PubRef p = seedPublication(seed, "vk", "post", "grabber", base);
            pubs.add(p);
            refs.add(new VkGrabberQueueJdbc.DeliveryRef(p.id(), p.runAt(), base));
        }
        var reserved = queueJdbc.reserveBatch(seed.accountId(), refs, Duration.ofHours(24), base, new Random(42L));
        assertThat(reserved.planned()).hasSize(30);

        for (int i = 0; i < 30; i++) {
            Instant slotAt = reserved.planned().get(i).slotAt();
            clock.set(slotAt);
            markQueued(pubs.get(i).id());
            assertThat(processor.process(pubs.get(i).id())).isTrue();
        }

        assertThat(vkCreatedCount.get()).isEqualTo(30);
        assertThat(vkCallTimes).hasSize(30);
        for (int i = 1; i < vkCallTimes.size(); i++) {
            long actualGap =
                    Duration.between(vkCallTimes.get(i - 1), vkCallTimes.get(i)).toSeconds();
            assertThat(actualGap).isBetween(180L, 300L);
        }
    }

    @Test
    void manualPostGoesImmediatelyEvenWhenCapFullAndConsumesBudget() {
        Seed seed = seedAccount(true, 1);
        bindChannel(seed, "vk");
        Instant t0 = clock.instant();

        // Manual post publishes immediately at t0 and consumes the daily budget (1/1)
        PubRef manual = seedPublication(seed, "vk", "post", "manual", t0);
        markQueued(manual.id());
        processor.process(manual.id());
        assertThat(vkCreatedCount.get()).isEqualTo(1);

        // Grabber post at t0 is deferred because manual post consumed the daily budget
        PubRef grabber1 = seedPublication(seed, "vk", "post", "grabber", t0);
        markQueued(grabber1.id());
        processor.process(grabber1.id());
        assertThat(vkCreatedCount.get()).isEqualTo(1);
        String g1State =
                jdbc.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, grabber1.id());
        assertThat(g1State).isEqualTo("failed_retryable");
        String g1Err =
                jdbc.queryForObject("SELECT error_code FROM publications WHERE id = ?", String.class, grabber1.id());
        assertThat(g1Err).isEqualTo(VkGrabberQueueConfig.REASON_DAILY_CAP);

        // Another manual post STILL publishes immediately right now even though cap is full!
        PubRef manual2 = seedPublication(seed, "vk", "post", "manual", t0);
        markQueued(manual2.id());
        processor.process(manual2.id());
        assertThat(vkCreatedCount.get()).isEqualTo(2);
    }

    @Test
    void preExistingGrabberDeliveryPublishesUnthrottledAfterEnableAndCountsTowardLimit() {
        Seed seed = seedAccount(false, 2);
        bindChannel(seed, "vk");
        Instant t0 = clock.instant();

        // Create pre-existing grabber deliveries BEFORE enabling mode (including one >24h old)
        PubRef pre1 = seedPublication(seed, "vk", "post", "grabber", t0);
        PubRef pre2 = seedPublication(seed, "vk", "post", "grabber", t0);
        PubRef preOld = seedPublication(seed, "vk", "post", "grabber", t0);
        jdbc.update(
                "UPDATE publications SET created_at = ? WHERE id = ?",
                Timestamp.from(t0.minus(Duration.ofMinutes(10))),
                pre1.id());
        jdbc.update(
                "UPDATE publications SET created_at = ? WHERE id = ?",
                Timestamp.from(t0.minus(Duration.ofMinutes(5))),
                pre2.id());
        jdbc.update(
                "UPDATE publications SET created_at = ? WHERE id = ?",
                Timestamp.from(t0.minus(Duration.ofHours(30))),
                preOld.id());

        // Enable safe-queue mode at t0 with limit = 2
        var boot = queueJdbc.enableSafeQueueMode(seed.accountId(), 2, "Europe/Samara", t0, new Random(5L));
        assertThat(boot.reservedDeliveries()).isEqualTo(0);

        // Pre-existing deliveries remain untouched and publish immediately (no 180s gap, no freshness cancel)
        markQueued(pre1.id());
        markQueued(pre2.id());
        markQueued(preOld.id());
        processor.process(pre1.id());
        processor.process(pre2.id());
        processor.process(preOld.id());
        assertThat(vkCreatedCount.get()).isEqualTo(3);

        // Post-enable grabber delivery is subject to the queue and deferred by the cap consumed above
        PubRef postEnable = seedPublication(seed, "vk", "post", "grabber", t0.plusSeconds(1));
        jdbc.update(
                "UPDATE publications SET created_at = ? WHERE id = ?",
                Timestamp.from(t0.plusSeconds(1)),
                postEnable.id());
        markQueued(postEnable.id());
        clock.set(t0.plusSeconds(1));
        processor.process(postEnable.id());
        assertThat(vkCreatedCount.get()).isEqualTo(3);
        String postState =
                jdbc.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, postEnable.id());
        assertThat(postState).isEqualTo("failed_retryable");
    }

    @Test
    void modeOffLeavesGrabberBehaviourUnchanged() {
        Seed seed = seedAccount(false, 1);
        bindChannel(seed, "vk");
        Instant t0 = clock.instant();

        PubRef g1 = seedPublication(seed, "vk", "post", "grabber", t0);
        PubRef g2 = seedPublication(seed, "vk", "post", "grabber", t0);
        markQueued(g1.id());
        markQueued(g2.id());
        processor.process(g1.id());
        processor.process(g2.id());

        // Both published immediately at t0 without gap or cap when mode is OFF.
        assertThat(vkCreatedCount.get()).isEqualTo(2);
    }

    @Test
    void unknownOutcomeHoldsSlotAndReconcilesWithoutResend() {
        Seed seed = seedAccount(true, 400);
        bindChannel(seed, "vk");
        Instant t0 = clock.instant();

        PubRef g1 = seedPublication(seed, "vk", "post", "grabber", t0);
        doAnswer(inv -> {
                    vkCreatedCount.incrementAndGet();
                    throw new RuntimeException(new TimeoutException("vk timeout after accept"));
                })
                .when(fakeSocial)
                .publish(any(), any(), anyString());
        // First reconcile returns inconclusive -> holds; simulate retry reconcile returning confirmed!
        when(fakeSocial.reconcile(any(), anyString(), any()))
                .thenReturn(PublishReconciliation.notFound())
                .thenReturn(
                        PublishReconciliation.confirmed(new PublishResult("-100_999", "https://vk.com/wall-100_999")));

        markQueued(g1.id());
        processor.process(g1.id());
        assertThat(vkCreatedCount.get()).isEqualTo(1);
        String resState = jdbc.queryForObject(
                "SELECT state FROM vk_grabber_slot_reservations WHERE publication_id = ?", String.class, g1.id());
        assertThat(resState).isEqualTo("unknown_outcome");

        // Retry: reconcile confirms existing post -> no 2nd publish call, reservation becomes consumed!
        markQueued(g1.id());
        processor.process(g1.id());
        assertThat(vkCreatedCount.get()).isEqualTo(1);
        String resStateAfter = jdbc.queryForObject(
                "SELECT state FROM vk_grabber_slot_reservations WHERE publication_id = ?", String.class, g1.id());
        assertThat(resStateAfter).isEqualTo("consumed");
    }

    @Test
    void staleWorkerAfterRescheduleExitsWithoutCallingVkAndReleasesInProgressState() {
        Seed seed = seedAccount(true, 400);
        bindChannel(seed, "vk");
        Instant t0 = clock.instant();

        PubRef g1 = seedPublication(seed, "vk", "post", "grabber", t0);
        queueJdbc.reserveBatch(
                seed.accountId(),
                List.of(new VkGrabberQueueJdbc.DeliveryRef(g1.id(), g1.runAt(), t0)),
                Duration.ofHours(24),
                t0,
                new Random(7L));
        // Simulate reschedule happening AFTER claimQueued (during media upload): bump version via reschedule
        // while the worker's claim still holds the older safeQueueVersion = 1.
        MediaPublishSupport rescheduleHook = mock(MediaPublishSupport.class);
        when(rescheduleHook.withOptionsMeta(any(), any())).thenAnswer(inv -> inv.getArgument(1));
        when(rescheduleHook.enrichDetailed(any(), any(), any(), any(), any(Boolean.class), any()))
                .thenAnswer(inv -> {
                    queueJdbc.rescheduleReservation(g1.id(), g1.runAt(), t0.plusSeconds(600), "manual_move", t0);
                    return new MediaPublishSupport.EnrichResult(inv.getArgument(1), false);
                });
        org.springframework.test.util.ReflectionTestUtils.setField(processor, "mediaPublishSupport", rescheduleHook);

        markQueued(g1.id());
        assertThat(processor.process(g1.id())).isTrue();
        assertThat(vkCreatedCount.get()).isZero();
        String stateAfter = jdbc.queryForObject("SELECT state FROM publications WHERE id = ?", String.class, g1.id());
        String lockedBy = jdbc.queryForObject("SELECT locked_by FROM publications WHERE id = ?", String.class, g1.id());
        Integer attempts =
                jdbc.queryForObject("SELECT attempts FROM publications WHERE id = ?", Integer.class, g1.id());
        assertThat(stateAfter).isEqualTo("pending");
        assertThat(lockedBy).isNull();
        assertThat(attempts).isZero();
    }

    @Test
    void tgOkMaxAndVkStoriesAreUntouchedByVkGrabberQueue() {
        Seed seed = seedAccount(true, 1);
        Instant t0 = clock.instant();

        for (String[] pair : new String[][] {{"tg", "post"}, {"ok", "post"}, {"max", "post"}, {"vk", "story"}}) {
            String net = pair[0];
            String kind = pair[1];
            UUID chId = seedChannel(seed.workspaceId(), seed.accountId(), net);
            when(channelResolver.context(seed.workspaceId(), chId, "-200", Network.fromCode(net)))
                    .thenReturn(new ChannelContext(
                            seed.workspaceId(),
                            chId,
                            "-200",
                            "token",
                            Network.fromCode(net),
                            null,
                            "group",
                            "active",
                            seed.accountId(),
                            Set.of("wall", "stories"),
                            1));
            PubRef p = seedPublicationForChannel(seed.workspaceId(), chId, net, kind, "grabber", t0);
            markQueued(p.id());
            processor.process(p.id());
        }
        assertThat(vkCreatedCount.get()).isEqualTo(4);
    }

    private void bindChannel(Seed seed, String net) {
        when(channelResolver.context(seed.workspaceId(), seed.channelId(), "-100", Network.fromCode(net)))
                .thenReturn(new ChannelContext(
                        seed.workspaceId(),
                        seed.channelId(),
                        "-100",
                        "token",
                        Network.fromCode(net),
                        null,
                        "group",
                        "active",
                        seed.accountId(),
                        Set.of("wall", "photos"),
                        1));
    }

    private void markQueued(UUID pubId) {
        jdbc.update(
                "UPDATE publications SET state = 'queued', locked_by = NULL, locked_until = NULL WHERE id = ?", pubId);
    }

    private record Seed(UUID workspaceId, UUID accountId, UUID channelId) {}

    private record PubRef(UUID id, Instant runAt) {}

    private Seed seedAccount(boolean enabled, int dailyLimit) {
        UUID userId = UuidV7.generate();
        UUID wsId = UuidV7.generate();
        UUID accId = UuidV7.generate();
        jdbc.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, 'Test')", userId, "proc-" + userId + "@example.com");
        jdbc.update("INSERT INTO workspaces (id, name, owner_user_id) VALUES (?, 'ws', ?)", wsId, userId);
        jdbc.update(
                """
                INSERT INTO social_accounts (
                    id, workspace_id, network, external_user_id, display_name,
                    grabber_safe_queue_enabled, grabber_safe_queue_enabled_at, grabber_daily_limit, timezone
                ) VALUES (?, ?, 'vk', ?, 'VK Acc', ?, ?, ?, 'Europe/Samara')
                """,
                accId,
                wsId,
                "vk-u-" + accId,
                enabled,
                enabled ? Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")) : null,
                dailyLimit);
        UUID chId = seedChannel(wsId, accId, "vk", "-100");
        return new Seed(wsId, accId, chId);
    }

    private UUID seedChannel(UUID wsId, UUID accId, String network) {
        return seedChannel(wsId, accId, network, "-200");
    }

    private UUID seedChannel(UUID wsId, UUID accId, String network, String externalId) {
        UUID chId = UuidV7.generate();
        jdbc.update(
                """
                INSERT INTO channels (
                    id, workspace_id, social_account_id, network, external_id, type, title, status
                ) VALUES (?, ?, ?, ?, ?, 'group', 'Group', 'active')
                """,
                chId,
                wsId,
                accId,
                network,
                externalId);
        return chId;
    }

    private PubRef seedPublication(Seed seed, String net, String contentKind, String sourceType, Instant runAt) {
        return seedPublicationForChannel(seed.workspaceId(), seed.channelId(), net, contentKind, sourceType, runAt);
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

    private PubRef seedPublicationForChannel(
            UUID wsId, UUID chId, String net, String contentKind, String sourceType, Instant runAt) {
        ensurePartition(runAt);
        UUID postId = UuidV7.generate();
        UUID varId = UuidV7.generate();
        UUID pubId = UuidV7.generate();
        jdbc.update(
                """
                INSERT INTO posts (id, workspace_id, status, base_content, source_type, content_kind)
                VALUES (?, ?, 'scheduled', '{"text":"hello"}'::jsonb, ?, ?)
                """,
                postId,
                wsId,
                sourceType,
                contentKind);
        jdbc.update(
                "INSERT INTO post_variants (id, post_id, channel_id, network, content) VALUES (?, ?, ?, ?, '{}'::jsonb)",
                varId,
                postId,
                chId,
                net);
        jdbc.update(
                """
                INSERT INTO publications (
                    id, run_at, workspace_id, post_id, variant_id, channel_id,
                    network, idempotency_key, state
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'pending')
                """,
                pubId,
                Timestamp.from(runAt),
                wsId,
                postId,
                varId,
                chId,
                net,
                "idem-" + pubId);
        return new PubRef(pubId, runAt);
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void set(Instant next) {
            this.current = next;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
