package ru.posts.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import ru.posts.ratelimit.Bucket4jSocialRateLimiter.LimitSpec;
import ru.posts.ratelimit.Bucket4jSocialRateLimiter.NetworkLimitConfig;

class RateLimitPenaltyStoreTest {

    @Test
    void penaltySurvivesLimiterRestartWhenStoreIsShared() {
        InMemoryRateLimitPenaltyStore store = new InMemoryRateLimitPenaltyStore();
        Bucket4jSocialRateLimiter first = limiter(store);
        first.penalize("vk", "acct-1", null, Duration.ofSeconds(30));

        Bucket4jSocialRateLimiter restarted = limiter(store);
        RateLimitDecision decision = restarted.tryAcquire("vk", "acct-1", null);
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.waitTime()).isGreaterThan(Duration.ofSeconds(1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void inMemoryStoreKeepsTheLaterDeadline() {
        InMemoryRateLimitPenaltyStore store = new InMemoryRateLimitPenaltyStore();
        var earlier = java.time.Instant.parse("2026-12-24T12:00:00Z");
        var later = earlier.plusSeconds(30);
        store.put("k", later);
        store.put("k", earlier);
        assertThat(store.get("k")).isEqualTo(later);
    }

    @SuppressWarnings("unchecked")
    private static Bucket4jSocialRateLimiter limiter(RateLimitPenaltyStore store) {
        ProxyManager<byte[]> proxyManager = Mockito.mock(ProxyManager.class);
        return new Bucket4jSocialRateLimiter(
                proxyManager,
                Map.of(
                        "vk",
                        new NetworkLimitConfig(
                                LimitSpec.perSecond(100), LimitSpec.perSecond(100), LimitSpec.perMinute(100))),
                new SimpleMeterRegistry(),
                store);
    }
}
