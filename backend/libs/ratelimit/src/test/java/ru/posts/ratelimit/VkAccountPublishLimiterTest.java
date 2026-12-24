package ru.posts.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class VkAccountPublishLimiterTest {

    @Test
    void minIntervalPacesTheSameAccount() {
        VkAccountPublishLimiter limiter = new VkAccountPublishLimiter(null, Duration.ofSeconds(2), 0);

        assertThat(limiter.tryAcquire("acct-a").allowed()).isTrue();
        RateLimitDecision second = limiter.tryAcquire("acct-a");
        assertThat(second.allowed()).isFalse();
        assertThat(second.waitTime()).isPositive();
        assertThat(limiter.tryAcquire("acct-b").allowed()).isTrue();
    }

    @Test
    void dailyLimitZeroDoesNotBlock() {
        VkAccountPublishLimiter limiter = new VkAccountPublishLimiter(null, Duration.ZERO, 0);
        limiter.recordWallPost("acct-a");
        limiter.recordWallPost("acct-a");
        assertThat(limiter.tryAcquire("acct-a").allowed()).isTrue();
    }

    @Test
    void dailyLimitDefersWhenCapIsReached() {
        VkAccountPublishLimiter limiter = new VkAccountPublishLimiter(null, Duration.ZERO, 1);
        assertThat(limiter.tryAcquire("acct-a").allowed()).isTrue();
        limiter.recordWallPost("acct-a");
        RateLimitDecision denied = limiter.tryAcquire("acct-a");
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.waitTime()).isGreaterThan(Duration.ofMinutes(1));
    }
}
