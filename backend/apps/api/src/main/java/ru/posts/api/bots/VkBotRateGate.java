package ru.posts.api.bots;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-token cooldown for VK errors 6 / 9 / 29. While a token is cooling down, callers skip the VK
 * request instead of retrying immediately.
 */
public class VkBotRateGate {

    private final Map<String, Instant> blockedUntil = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastCallAt = new ConcurrentHashMap<>();
    private final Duration minInterval;

    public VkBotRateGate() {
        this(Duration.ofMillis(350));
    }

    public VkBotRateGate(Duration minInterval) {
        this.minInterval = minInterval == null ? Duration.ofMillis(350) : minInterval;
    }

    public boolean allow(String tokenKey) {
        if (tokenKey == null || tokenKey.isBlank()) {
            return false;
        }
        Instant now = Instant.now();
        Instant blocked = blockedUntil.get(tokenKey);
        if (blocked != null && blocked.isAfter(now)) {
            return false;
        }
        Instant last = lastCallAt.get(tokenKey);
        if (last != null && last.plus(minInterval).isAfter(now)) {
            return false;
        }
        lastCallAt.put(tokenKey, now);
        return true;
    }

    public Duration remaining(String tokenKey) {
        Instant blocked = blockedUntil.get(tokenKey);
        if (blocked == null) {
            return Duration.ZERO;
        }
        Duration left = Duration.between(Instant.now(), blocked);
        return left.isNegative() ? Duration.ZERO : left;
    }

    public void onVkError(String tokenKey, int errorCode) {
        Duration cooldown =
                switch (errorCode) {
                    case 6 -> Duration.ofSeconds(5);
                    case 9 -> Duration.ofHours(1);
                    case 29 -> Duration.ofMinutes(15);
                    default -> Duration.ZERO;
                };
        if (!cooldown.isZero() && tokenKey != null) {
            blockedUntil.put(tokenKey, Instant.now().plus(cooldown));
        }
    }

    public boolean isRateLimitCode(int errorCode) {
        return errorCode == 6 || errorCode == 9 || errorCode == 29;
    }
}
