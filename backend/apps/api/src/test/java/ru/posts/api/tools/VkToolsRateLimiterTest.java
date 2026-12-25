package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class VkToolsRateLimiterTest {

    @Test
    void waitsBetweenCallsForTheSameToken() {
        List<Long> sleeps = new ArrayList<>();
        VkToolsRateLimiter limiter = new VkToolsRateLimiter(450, 0, duration -> sleeps.add(duration.toMillis()));
        limiter.acquire("acc");
        limiter.acquire("acc");
        assertThat(sleeps).isNotEmpty();
        assertThat(sleeps.get(0)).isGreaterThan(0);
        limiter.backoff(0);
        assertThat(sleeps.get(sleeps.size() - 1)).isGreaterThanOrEqualTo(1000);
        limiter.penalize("acc");
        limiter.acquire("acc");
        assertThat(limiter.extraIntervalMs("acc")).isGreaterThan(0);
        assertThat(sleeps.get(sleeps.size() - 1)).isGreaterThanOrEqualTo(450);
    }

    @Test
    void zeroIntervalDoesNotSleep() {
        List<Duration> sleeps = new ArrayList<>();
        VkToolsRateLimiter limiter = new VkToolsRateLimiter(0, 0, sleeps::add);
        limiter.acquire("acc");
        limiter.acquire("acc");
        assertThat(sleeps).isEmpty();
    }
}
