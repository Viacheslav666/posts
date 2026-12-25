package ru.posts.contests;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-token cooldown after VK errors 6 / 9 / 29. Callers must wait out the cooldown instead of
 * retrying immediately.
 */
public final class VkRateLimitGuard {

    public static final int TOO_MANY_PER_SECOND = 6;
    public static final int FLOOD_CONTROL = 9;
    public static final int RATE_LIMIT_REACHED = 29;

    private final ConcurrentHashMap<String, AtomicLong> cooldownUntilMs = new ConcurrentHashMap<>();
    private final Sleeper sleeper;

    public VkRateLimitGuard() {
        this(millis -> {
            if (millis > 0) {
                Thread.sleep(millis);
            }
        });
    }

    public VkRateLimitGuard(Sleeper sleeper) {
        this.sleeper = sleeper;
    }

    public static boolean isRateLimit(Integer errorCode) {
        return errorCode != null
                && (errorCode == TOO_MANY_PER_SECOND || errorCode == FLOOD_CONTROL || errorCode == RATE_LIMIT_REACHED);
    }

    public void await(String key) throws InterruptedException {
        String bucket = key == null || key.isBlank() ? "vk" : key;
        AtomicLong until = cooldownUntilMs.get(bucket);
        if (until == null) {
            return;
        }
        long wait = until.get() - System.currentTimeMillis();
        if (wait > 0) {
            sleeper.sleep(wait);
        }
    }

    public Duration backoff(int errorCode, int attempt) {
        int capped = Math.max(0, Math.min(attempt, 4));
        long base = errorCode == FLOOD_CONTROL ? 2000L : 400L;
        long millis = base * (1L << capped);
        if (errorCode == RATE_LIMIT_REACHED) {
            millis = Math.max(millis, 5000L);
        }
        return Duration.ofMillis(Math.min(millis, 20_000L));
    }

    public void cooldown(String key, Duration wait) {
        String bucket = key == null || key.isBlank() ? "vk" : key;
        long until = System.currentTimeMillis() + Math.max(0L, wait.toMillis());
        cooldownUntilMs.compute(bucket, (ignored, current) -> {
            if (current == null) {
                return new AtomicLong(until);
            }
            current.accumulateAndGet(until, Math::max);
            return current;
        });
    }

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
