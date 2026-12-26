package ru.posts.api.tools;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Per-token VK tools budget: at most ~2 requests per second, plus jitter. Destructive jobs share this
 * limiter so a bulk delete cannot hammer the VK API.
 */
@Component
@Profile("!openapi")
public class VkToolsRateLimiter {

    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final long minIntervalMs;
    private final long jitterMs;
    private final Sleeper sleeper;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> lastCallAt = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> extraIntervalMs = new ConcurrentHashMap<>();

    @Autowired
    public VkToolsRateLimiter(
            @Value("${posts.tools.vk.min-interval-ms:450}") long minIntervalMs,
            @Value("${posts.tools.vk.jitter-ms:150}") long jitterMs) {
        this(minIntervalMs, jitterMs, duration -> Thread.sleep(duration.toMillis()));
    }

    VkToolsRateLimiter(long minIntervalMs, long jitterMs, Sleeper sleeper) {
        this.minIntervalMs = Math.max(0, minIntervalMs);
        this.jitterMs = Math.max(0, jitterMs);
        this.sleeper = sleeper;
    }

    public void acquire(String key) {
        String bucket = key == null || key.isBlank() ? "vk-tools" : key;
        Object lock = locks.computeIfAbsent(bucket, ignored -> new Object());
        synchronized (lock) {
            long now = System.currentTimeMillis();
            Long last = lastCallAt.get(bucket);
            long wait = 0;
            if (last != null) {
                long jitter = jitterMs == 0 ? 0 : ThreadLocalRandom.current().nextLong(jitterMs + 1);
                long extra = extraIntervalMs.getOrDefault(bucket, 0L);
                wait = minIntervalMs + extra + jitter - (now - last);
            }
            if (wait > 0) {
                sleep(wait);
            }
            lastCallAt.put(bucket, System.currentTimeMillis());
        }
    }

    public void backoff(int attempt) {
        long base = Math.min(30_000L, 1000L * (1L << Math.min(attempt, 5)));
        long jitter = jitterMs == 0 ? 0 : ThreadLocalRandom.current().nextLong(Math.max(1, jitterMs));
        sleep(base + jitter);
    }

    /** After VK error 6, slow this token further instead of keeping the original pace. */
    public void penalize(String key) {
        String bucket = key == null || key.isBlank() ? "vk-tools" : key;
        extraIntervalMs.merge(bucket, Math.max(minIntervalMs, 350L), (current, add) -> Math.min(2_000L, current + add));
    }

    long extraIntervalMs(String key) {
        String bucket = key == null || key.isBlank() ? "vk-tools" : key;
        return extraIntervalMs.getOrDefault(bucket, 0L);
    }

    private void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            sleeper.sleep(Duration.ofMillis(millis));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("VK tools wait interrupted", ex);
        }
    }
}
