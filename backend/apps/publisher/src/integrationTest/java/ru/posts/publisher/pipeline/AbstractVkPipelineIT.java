package ru.posts.publisher.pipeline;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import ru.posts.publisher.PublisherApplication;
import ru.posts.publisher.service.PublicationProcessor;
import ru.posts.testsupport.emulator.SocialEmulatorProcess;

/** Publisher IT base with {@code posts.publisher.network=vk} against the social-emulator. */
@SpringBootTest(classes = PublisherApplication.class)
abstract class AbstractVkPipelineIT {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = SharedPipelineInfra.POSTGRES;

    @ServiceConnection
    static final RabbitMQContainer RABBIT = SharedPipelineInfra.RABBIT_VK;

    static final GenericContainer<?> REDIS = SharedPipelineInfra.REDIS;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected TestDispatchHelper dispatchService;

    @Autowired
    protected PublicationProcessor publicationProcessor;

    @Autowired
    protected CircuitBreaker socialCircuitBreaker;

    protected static SocialEmulatorProcess emulator() {
        return SharedPipelineInfra.emulator();
    }

    @BeforeEach
    void resetEmulator() throws Exception {
        emulator().reset();
        socialCircuitBreaker.reset();
    }

    @DynamicPropertySource
    static void registerVkProps(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("posts.ratelimit.redis-uri", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        registry.add("posts.publisher.network", () -> "vk");
        registry.add("posts.publisher.pod-name", () -> "publisher-vk-it");
        registry.add("posts.social.vk.base-url", () -> emulator().baseUrl());
        registry.add("posts.social.vk.token-url", () -> emulator().baseUrl() + "/oauth2/auth");
        registry.add("posts.social.vk.read-timeout", () -> "5s");
        registry.add("posts.ratelimit.enabled", () -> "true");
        // Production VK token budget is 3/s. A story is two method calls, and these tests redeliver
        // in the same second, so the suite uses the same headroom as the Telegram IT limits.
        registry.add("posts.ratelimit.networks.vk.global-per-second", () -> "500");
        registry.add("posts.ratelimit.networks.vk.token-per-second", () -> "500");
        registry.add("posts.ratelimit.networks.vk.chat-per-minute", () -> "10000");
        registry.add("posts.publisher.prefetch", () -> "50");
        registry.add("posts.publisher.publish-timeout", () -> "30s");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "20");
        registry.add("spring.rabbitmq.publisher-confirm-type", () -> "correlated");
        registry.add("spring.rabbitmq.publisher-returns", () -> "true");
        registry.add("server.port", () -> "0");
        // Shared s3mock — required for QA-13 real-file stories; keeps one VK Spring context.
        registry.add("posts.s3.enabled", () -> "true");
        registry.add("posts.s3.endpoint", SharedPipelineInfra::s3Endpoint);
        registry.add("posts.s3.bucket", () -> SharedPipelineInfra.S3_BUCKET);
        registry.add("posts.s3.access-key", () -> SharedPipelineInfra.S3_ACCESS_KEY);
        registry.add("posts.s3.secret-key", () -> SharedPipelineInfra.S3_SECRET_KEY);
        registry.add("posts.s3.path-style-access", () -> "true");
        registry.add("posts.s3.region", () -> "us-east-1");
    }
}
