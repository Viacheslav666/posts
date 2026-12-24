package ru.posts.grabber.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;

class GrabberVkRateLimitTest {

    @Test
    void accountKeyDoesNotContainTheToken() {
        String key = GrabberVkRateLimit.accountKey("super-secret-token");
        assertThat(key).startsWith("grabber:");
        assertThat(key).doesNotContain("super-secret-token");
        assertThat(GrabberVkRateLimit.accountKey("super-secret-token")).isEqualTo(key);
    }

    @Test
    void acquireRetriesShortWaitsThenAllows() {
        AtomicInteger calls = new AtomicInteger();
        SocialRateLimiter limiter = (network, account, chat) -> {
            if (calls.getAndIncrement() == 0) {
                return RateLimitDecision.deny(Duration.ofMillis(1));
            }
            return RateLimitDecision.allow();
        };
        assertThat(GrabberVkRateLimit.acquire(limiter, "token")).isTrue();
        assertThat(calls.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void acquireGivesUpOnLongWait() {
        SocialRateLimiter limiter = (network, account, chat) -> RateLimitDecision.deny(Duration.ofSeconds(30));
        assertThat(GrabberVkRateLimit.acquire(limiter, "token")).isFalse();
    }

    @Test
    void zeroBackoffDoesNotSleep() {
        long started = System.nanoTime();
        GrabberVkRateLimit.sleepBackoff(0, 3);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(200));
    }
}
