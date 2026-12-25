package ru.posts.grabber.fetch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.ratelimit.VkRateLimitCooldown;

/** Shared VK rate-limit and backoff helpers for grabber wall reads and media uploads. */
public final class GrabberVkRateLimit {

    private static final Duration MAX_INLINE_WAIT = Duration.ofSeconds(2);

    private GrabberVkRateLimit() {}

    public static String accountKey(String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            return "grabber-unscoped";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(accessToken.getBytes(StandardCharsets.UTF_8));
            return "grabber:" + HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (Exception ex) {
            return "grabber-unscoped";
        }
    }

    /**
     * Waits briefly for a limiter slot. Returns false when the wait is longer than the inline cap so
     * the caller can surface a rate-limit page instead of blocking the grabber thread.
     */
    public static boolean acquire(SocialRateLimiter rateLimiter, String accessToken) {
        if (rateLimiter == null) {
            return true;
        }
        if (VkRateLimitCooldown.tokenCoolingDown(rateLimiter, accessToken)) {
            return false;
        }
        String key = accountKey(accessToken);
        for (int i = 0; i < 4; i++) {
            RateLimitDecision decision = rateLimiter.tryAcquire("vk", key, null);
            if (decision.allowed()) {
                return true;
            }
            Duration wait = decision.waitTime() == null ? Duration.ofMillis(200) : decision.waitTime();
            if (wait.compareTo(MAX_INLINE_WAIT) > 0) {
                return false;
            }
            sleep(wait);
        }
        return rateLimiter.tryAcquire("vk", key, null).allowed();
    }

    public static void sleepBackoff(long retryBackoffMs, int attempt) {
        if (retryBackoffMs <= 0) {
            return;
        }
        long base = retryBackoffMs * (1L << Math.max(0, attempt - 1));
        long jitter = ThreadLocalRandom.current().nextLong(0, Math.max(1L, base / 2 + 1));
        sleep(Duration.ofMillis(base + jitter));
    }

    private static void sleep(Duration wait) {
        long millis = Math.max(0L, wait.toMillis());
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
