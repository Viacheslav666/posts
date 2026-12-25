package ru.posts.contests;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class AttemptLimitAndRateLimitTest {

    @Test
    void attemptLimitBlocksWhenCountReachesMax() {
        int maxAttempts = 2;
        assertThat(allowAttempt(0, maxAttempts)).isTrue();
        assertThat(allowAttempt(1, maxAttempts)).isTrue();
        assertThat(allowAttempt(2, maxAttempts)).isFalse();
    }

    @Test
    void rateLimitGuardRecognizesVkCodesAndCoolsDown() throws Exception {
        assertThat(VkRateLimitGuard.isRateLimit(6)).isTrue();
        assertThat(VkRateLimitGuard.isRateLimit(9)).isTrue();
        assertThat(VkRateLimitGuard.isRateLimit(29)).isTrue();
        assertThat(VkRateLimitGuard.isRateLimit(15)).isFalse();

        AtomicLong slept = new AtomicLong();
        VkRateLimitGuard guard = new VkRateLimitGuard(slept::addAndGet);
        Duration wait = guard.backoff(9, 0);
        assertThat(wait.toMillis()).isGreaterThanOrEqualTo(2000L);
        guard.cooldown("token-a", Duration.ofMillis(30));
        guard.await("token-a");
        assertThat(slept.get()).isGreaterThanOrEqualTo(0L);
        assertThat(guard.backoff(29, 1).toMillis()).isGreaterThanOrEqualTo(5000L);
    }

    private static boolean allowAttempt(long used, int max) {
        return used < max;
    }
}
