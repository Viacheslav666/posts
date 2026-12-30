package ru.posts.scheduler.vk;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.posts.common.uuid.UuidV7;
import ru.posts.scheduler.SchedulerApplication;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

/**
 * Boots the real {@link SchedulerApplication} context against Testcontainers Postgres (Flyway applies
 * all migrations, including V66), Redis and RabbitMQ, with a local stub standing in for VK ID.
 */
@SpringBootTest(
        classes = SchedulerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "posts.channels.vk-authorization-uri=https://id.vk.ru/authorize",
            "posts.channels.vk-client-id=test-client",
            "posts.channels.vk-scopes=groups wall photos video docs",
            "posts.channels.vk-redirect-uri=https://example.test/callback",
            "posts.vk.narrowed-refresh-retry-interval-ms=3600000",
            "posts.vk.token-refresh-interval-ms=3600000",
            "posts.vk.overdue-waiting-permissions-cancel-interval-ms=3600000"
        })
@Testcontainers
class VkSchedulerApplicationContextTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static final String FULL = "groups wall photos video docs";
    private static final VkIdStub VK = VkIdStub.start();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        String redisUri = "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("posts.ratelimit.redis-uri", () -> redisUri);
        // Contains oauth2/auth so the refresher runs in VK ID mode, but points at the local stub.
        registry.add("posts.channels.vk-token-uri", () -> "http://127.0.0.1:" + VK.port() + "/oauth2/auth");
    }

    @AfterAll
    static void stopStub() {
        VK.stop();
    }

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private VkIdUserTokenRefresher refresher;

    private final TokenCryptoService crypto = TokenCryptoService.fromKeyMaterial("local-dev-posts-kek");

    @BeforeEach
    void reset() {
        VK.reset();
    }

    @Test
    void realContextRegistersRetryAndOverdueJobsButNotProactiveRefreshByDefault() {
        assertThat(context.getBeanNamesForType(VkIdUserTokenRefresher.class)).hasSize(1);
        assertThat(context.getBeanNamesForType(VkNarrowedRefreshRetryScheduler.class))
                .hasSize(1);
        assertThat(context.getBeanNamesForType(VkOverdueWaitingPermissionsScheduler.class))
                .hasSize(1);
        assertThat(context.getBeanNamesForType(VkTokenRefreshScheduler.class)).isEmpty();
        String version = jdbc.queryForObject(
                "select version from flyway_schema_history where success order by installed_rank desc limit 1",
                String.class);
        assertThat(Integer.parseInt(version)).isGreaterThanOrEqualTo(66);
    }

    @Test
    void dueNarrowedAccountIsRetriedByTheSchedulerJobAndRecovers() {
        Account a = seedRetryingAccount(1, Duration.ofSeconds(-5));
        VK.respondWith(FULL);

        int attempted = context.getBean(VkNarrowedRefreshRetryScheduler.class).retryDueAccounts(Instant.now());

        assertThat(attempted).isGreaterThanOrEqualTo(1);
        assertThat(VK.requestsFor("rt-" + a.id)).hasSize(1);
        Map<String, Object> row = account(a.id);
        assertThat(row.get("refresh_retry_count")).isEqualTo(0);
        assertThat(row.get("refresh_retry_after")).isNull();
        assertThat(row.get("connection_state")).isEqualTo("ACTIVE");
        assertThat(row.get("status")).isEqualTo("active");
        assertThat(row.get("publishing_paused")).isEqualTo(false);
        assertThat(((Number) row.get("token_version")).intValue()).isEqualTo(6);
        assertThat(publicationState(a.publicationId)).isEqualTo("pending");
    }

    @Test
    void notYetDueAccountIsNotRetried() {
        Account a = seedRetryingAccount(1, Duration.ofMinutes(3));
        VK.respondWith(FULL);

        context.getBean(VkNarrowedRefreshRetryScheduler.class).retryDueAccounts(Instant.now());

        assertThat(VK.requestsFor("rt-" + a.id)).isEmpty();
        assertThat(account(a.id).get("refresh_retry_count")).isEqualTo(1);
    }

    @Test
    void repeatedNarrowedRetriesFollowBackoffAndEndInReauthRequired() {
        Account a = seedRetryingAccount(1, Duration.ofSeconds(-5));
        VK.respondWith("vkid.personal_info");
        VkNarrowedRefreshRetryScheduler job = context.getBean(VkNarrowedRefreshRetryScheduler.class);

        job.retryDueAccounts(Instant.now());
        Map<String, Object> after1 = account(a.id);
        assertThat(after1.get("refresh_retry_count")).isEqualTo(2);
        assertThat(minutesUntil(after1.get("refresh_retry_after"))).isBetween(4.0, 5.1);
        assertThat(after1.get("connection_reason")).isEqualTo("refresh_scope_narrowed_retrying");

        // Not due yet: nothing happens.
        job.retryDueAccounts(Instant.now());
        assertThat(VK.requestsFor("rt-" + a.id)).hasSize(1);

        makeDue(a.id);
        job.retryDueAccounts(Instant.now());
        Map<String, Object> after2 = account(a.id);
        assertThat(after2.get("refresh_retry_count")).isEqualTo(3);
        assertThat(minutesUntil(after2.get("refresh_retry_after"))).isBetween(9.0, 10.1);

        makeDue(a.id);
        job.retryDueAccounts(Instant.now());
        Map<String, Object> fin = account(a.id);
        assertThat(fin.get("refresh_retry_count")).isEqualTo(4);
        assertThat(fin.get("refresh_retry_after")).isNull();
        assertThat(fin.get("status")).isEqualTo("reauth_required");
        assertThat(fin.get("connection_state")).isEqualTo("REAUTH_REQUIRED");
        assertThat(fin.get("connection_reason")).isEqualTo("refresh_scope_narrowed");
        assertThat(VK.totalRequests()).isEqualTo(3);

        // Final state is not retried again.
        job.retryDueAccounts(Instant.now());
        assertThat(VK.totalRequests()).isEqualTo(3);
    }

    @Test
    void concurrentRetryAndPublisherRefreshUseTheSingleUseTokenOnlyOnce() throws Exception {
        Account a = seedRetryingAccount(1, Duration.ofSeconds(-5));
        VK.respondWith(FULL);
        VK.delayMillis(700);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> retry = pool.submit(() -> {
                await(start);
                context.getBean(VkNarrowedRefreshRetryScheduler.class).retryDueAccounts(Instant.now());
            });
            Future<?> publisher = pool.submit(() -> {
                await(start);
                refresher.refreshedAccess(a.id);
            });
            start.countDown();
            retry.get(30, TimeUnit.SECONDS);
            publisher.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(VK.requestsFor("rt-" + a.id)).hasSize(1);
        assertThat(((Number) account(a.id).get("token_version")).intValue()).isEqualTo(6);
    }

    @Test
    void scheduledEntryPointRunsTheRetry() throws Exception {
        Account a = seedRetryingAccount(1, Duration.ofSeconds(-5));
        VK.respondWith(FULL);
        waitForLockExpiry();

        context.getBean(VkNarrowedRefreshRetryScheduler.class).retryDueAccounts();

        assertThat(VK.requestsFor("rt-" + a.id)).hasSize(1);
        assertThat(account(a.id).get("connection_state")).isEqualTo("ACTIVE");
    }

    @Test
    void shedLockPreventsTwoInstancesRunningTheRetryJobAtOnce() throws Exception {
        Account a = seedRetryingAccount(1, Duration.ofSeconds(-5));
        VK.respondWith(FULL);
        VK.delayMillis(1500);
        waitForLockExpiry();
        VkNarrowedRefreshRetryScheduler job = context.getBean(VkNarrowedRefreshRetryScheduler.class);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> {
                job.retryDueAccounts();
            });
            Thread.sleep(300);
            Future<?> second = pool.submit(() -> {
                job.retryDueAccounts();
            });
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(VK.requestsFor("rt-" + a.id)).hasSize(1);
    }

    /** lockAtLeastFor is 10s: a previous run of the scheduled method keeps the lock until then. */
    private static void waitForLockExpiry() throws InterruptedException {
        Thread.sleep(11_000);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private record Account(UUID id, UUID workspaceId, UUID publicationId) {}

    private Account seedRetryingAccount(int retryCount, Duration retryAfterFromNow) {
        UUID userId = UuidV7.generate();
        UUID workspaceId = UuidV7.generate();
        UUID accountId = UuidV7.generate();
        UUID channelId = UuidV7.generate();
        UUID planId = jdbc.queryForObject("SELECT id FROM plans WHERE code = 'free'", UUID.class);
        jdbc.update(
                "INSERT INTO users (id, email, name) VALUES (?, ?, ?)",
                userId,
                "vk-retry-" + userId + "@example.test",
                "VK Retry");
        jdbc.update(
                "INSERT INTO workspaces (id, name, owner_user_id, plan_id, billing_status) VALUES (?, ?, ?, ?, 'trial')",
                workspaceId,
                "VK Retry WS",
                userId,
                planId);
        byte[] dek = crypto.generateDek();
        jdbc.update(
                "INSERT INTO workspace_data_keys (workspace_id, dek_enc, key_version, created_at) VALUES (?, ?, 1, now())",
                workspaceId,
                crypto.wrapDek(dek));
        jdbc.update(
                """
                INSERT INTO social_accounts (id, workspace_id, network, external_user_id, display_name,
                    access_token_enc, refresh_token_enc, token_expires_at, device_id, token_version, scopes,
                    scopes_confirmed, last_known_scopes, lost_scopes, status, connection_state, connection_reason,
                    publishing_paused, refresh_retry_count, refresh_retry_after)
                VALUES (?, ?, 'vk', ?, 'vk-user', ?, ?, ?, 'device-1', 5, '{vkid.personal_info}',
                    true, '{groups,wall,photos,video,docs}', '{groups,wall,photos,video,docs}', 'active',
                    'TEMPORARILY_BLOCKED', 'refresh_scope_narrowed_retrying', true, ?, ?)
                """,
                accountId,
                workspaceId,
                "vk-" + accountId,
                crypto.seal(dek, "at-" + accountId),
                crypto.seal(dek, "rt-" + accountId),
                Timestamp.from(Instant.now().plus(Duration.ofMinutes(50))),
                retryCount,
                Timestamp.from(Instant.now().plus(retryAfterFromNow)));
        jdbc.update(
                """
                INSERT INTO channels (id, workspace_id, social_account_id, network, external_id, type, title, status)
                VALUES (?, ?, ?, 'vk', ?, 'group', 'Wall Group', 'active')
                """,
                channelId,
                workspaceId,
                accountId,
                "-" + channelId.toString().replace("-", "").substring(0, 12));
        UUID postId = UuidV7.generate();
        UUID variantId = UuidV7.generate();
        UUID publicationId = UuidV7.generate();
        Instant runAt = Instant.now().plus(Duration.ofHours(2));
        jdbc.update(
                "INSERT INTO posts (id, workspace_id, title, base_content, status, scheduled_at) VALUES (?, ?, 'retry', '{}'::jsonb, 'queued', ?)",
                postId,
                workspaceId,
                Timestamp.from(runAt));
        jdbc.update(
                "INSERT INTO post_variants (id, post_id, channel_id, network, content, options) VALUES (?, ?, ?, 'vk', '{}'::jsonb, '{}'::jsonb)",
                variantId,
                postId,
                channelId);
        jdbc.update(
                """
                INSERT INTO publications (id, workspace_id, post_id, variant_id, channel_id, network, run_at, idempotency_key, state, error_code)
                VALUES (?, ?, ?, ?, ?, 'vk', ?, ?, 'waiting_permissions', 'refresh_scope_narrowed_retrying')
                """,
                publicationId,
                workspaceId,
                postId,
                variantId,
                channelId,
                Timestamp.from(runAt),
                "retry-" + publicationId);
        return new Account(accountId, workspaceId, publicationId);
    }

    private Map<String, Object> account(UUID id) {
        return jdbc.queryForMap("select * from social_accounts where id = ?", id);
    }

    private String publicationState(UUID id) {
        return jdbc.queryForObject("select state from publications where id = ?", String.class, id);
    }

    private void makeDue(UUID id) {
        jdbc.update(
                "update social_accounts set refresh_retry_after = ? where id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)),
                id);
    }

    private static double minutesUntil(Object ts) {
        Instant t = ((Timestamp) ts).toInstant();
        return Duration.between(Instant.now(), t).toMillis() / 60000.0;
    }

    /** Local VK ID token endpoint stub. Echoes the request state and records refresh tokens it received. */
    static final class VkIdStub {
        private final HttpServer server;
        private final List<String> refreshTokens = new CopyOnWriteArrayList<>();
        private final AtomicInteger issued = new AtomicInteger();
        private volatile String scope = FULL;
        private volatile long delay;

        private VkIdStub(HttpServer server) {
            this.server = server;
        }

        static VkIdStub start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                VkIdStub stub = new VkIdStub(server);
                server.createContext("/oauth2/auth", stub::handle);
                server.setExecutor(Executors.newCachedThreadPool());
                server.start();
                return stub;
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        }

        int port() {
            return server.getAddress().getPort();
        }

        void stop() {
            server.stop(0);
        }

        void reset() {
            refreshTokens.clear();
            scope = FULL;
            delay = 0;
        }

        void respondWith(String scope) {
            this.scope = scope;
        }

        void delayMillis(long ms) {
            this.delay = ms;
        }

        int totalRequests() {
            return refreshTokens.size();
        }

        List<String> requestsFor(String refreshToken) {
            return refreshTokens.stream().filter(refreshToken::equals).toList();
        }

        private void handle(com.sun.net.httpserver.HttpExchange ex) throws IOException {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> form = new HashMap<>();
            for (String part : body.split("&")) {
                int eq = part.indexOf('=');
                if (eq > 0) {
                    form.put(
                            URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8),
                            URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
            refreshTokens.add(form.get("refresh_token"));
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
            int n = issued.incrementAndGet();
            String json = "{\"access_token\":\"stub-at-" + n + "\",\"refresh_token\":\"stub-rt-" + n
                    + "\",\"expires_in\":3600,\"scope\":\"" + scope + "\",\"state\":\""
                    + form.getOrDefault("state", "") + "\"}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        }
    }
}
