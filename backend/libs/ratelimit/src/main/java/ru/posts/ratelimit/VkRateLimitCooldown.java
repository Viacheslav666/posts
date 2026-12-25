package ru.posts.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import ru.posts.ratelimit.config.VkRateLimitCooldownProperties;

/**
 * Shared VK API cooldown for grabber, publisher and other background jobs. Error #29 and #9 stop
 * retries and pause the token. Error #6 keeps a short jittered backoff unless it repeats.
 */
public final class VkRateLimitCooldown {

    public static final int TOO_MANY_PER_SECOND = 6;
    public static final int FLOOD_CONTROL = 9;
    public static final int RATE_LIMIT_REACHED = 29;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private VkRateLimitCooldown() {}

    public static boolean isHardCooldown(Integer code) {
        return code != null && (code == FLOOD_CONTROL || code == RATE_LIMIT_REACHED);
    }

    public static boolean shouldStopRetrying(Integer code) {
        return isHardCooldown(code);
    }

    public static boolean isVkRateLimit(Integer code) {
        return code != null && (code == TOO_MANY_PER_SECOND || code == FLOOD_CONTROL || code == RATE_LIMIT_REACHED);
    }

    /**
     * Pause length for this hit. {@code consecutiveHits} is 1 on the first matching error after a
     * successful call.
     */
    public static Duration pauseFor(int code, int consecutiveHits, VkRateLimitCooldownProperties properties) {
        VkRateLimitCooldownProperties props = properties == null ? new VkRateLimitCooldownProperties() : properties;
        int hits = Math.max(1, consecutiveHits);
        if (code == RATE_LIMIT_REACHED) {
            Duration base = positive(props.getRateLimitPause(), Duration.ofHours(1));
            Duration max = positive(props.getRateLimitPauseMax(), Duration.ofHours(4));
            long multiplier = 1L << Math.min(8, hits - 1);
            Duration escalated = base.multipliedBy(multiplier);
            return escalated.compareTo(max) > 0 ? max : escalated;
        }
        if (code == FLOOD_CONTROL) {
            return positive(props.getFloodPause(), Duration.ofMinutes(15));
        }
        if (code == TOO_MANY_PER_SECOND && hits >= props.getTooManyRepeatThreshold()) {
            return positive(props.getTooManyRepeatPause(), Duration.ofMinutes(2));
        }
        return Duration.ZERO;
    }

    public static boolean shouldPauseRule(int code, int consecutiveHits, VkRateLimitCooldownProperties properties) {
        return pauseFor(code, consecutiveHits, properties).compareTo(Duration.ZERO) > 0;
    }

    public static String errorLabel(int code) {
        return switch (code) {
            case RATE_LIMIT_REACHED -> "Rate limit reached";
            case FLOOD_CONTROL -> "Flood control";
            case TOO_MANY_PER_SECOND -> "Too many requests per second";
            default -> "rate limit";
        };
    }

    public static String russianReason(int code, Instant until, ZoneId zone) {
        ZoneId zoneId = zone == null ? ZoneId.of("Europe/Moscow") : zone;
        Instant when = until == null ? Instant.now() : until;
        return "Приостановлено из-за ошибки VK API #"
                + code
                + " «"
                + errorLabel(code)
                + "» до "
                + STAMP.withZone(zoneId).format(when);
    }

    public static String russianReason(int code, Instant until, VkRateLimitCooldownProperties properties) {
        VkRateLimitCooldownProperties props = properties == null ? new VkRateLimitCooldownProperties() : properties;
        return russianReason(code, until, props.zoneId());
    }

    /** Stable per-token key. Never contains the raw token. */
    public static String tokenKey(String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            return "vk-token-unscoped";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(accessToken.getBytes(StandardCharsets.UTF_8));
            return "vk-token:" + HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (Exception ex) {
            return "vk-token-unscoped";
        }
    }

    public static String penaltyStoreKey(String accountKey) {
        return "rl:vk:token:" + accountKey;
    }

    public static void applyTokenCooldown(
            SocialRateLimiter rateLimiter, String accessToken, String accountKey, Duration pause) {
        applyTokenCooldown(rateLimiter, null, accessToken, accountKey, pause);
    }

    public static void applyTokenCooldown(
            SocialRateLimiter rateLimiter,
            RateLimitPenaltyStore penaltyStore,
            String accessToken,
            String accountKey,
            Duration pause) {
        if (pause == null || pause.isZero() || pause.isNegative()) {
            return;
        }
        Instant until = Instant.now().plus(pause);
        putPenalty(penaltyStore, tokenKey(accessToken), until);
        if (accountKey != null && !accountKey.isBlank()) {
            putPenalty(penaltyStore, accountKey, until);
        }
        if (rateLimiter == null) {
            return;
        }
        rateLimiter.penalize("vk", tokenKey(accessToken), null, pause);
        if (accountKey != null && !accountKey.isBlank()) {
            rateLimiter.penalize("vk", accountKey, null, pause);
        }
    }

    public static void clearTokenCooldown(SocialRateLimiter rateLimiter, String accessToken, String accountKey) {
        clearTokenCooldown(rateLimiter, null, accessToken, accountKey);
    }

    public static void clearTokenCooldown(
            SocialRateLimiter rateLimiter, RateLimitPenaltyStore penaltyStore, String accessToken, String accountKey) {
        clearPenalty(penaltyStore, tokenKey(accessToken));
        if (accountKey != null && !accountKey.isBlank()) {
            clearPenalty(penaltyStore, accountKey);
        }
        if (rateLimiter == null) {
            return;
        }
        rateLimiter.clearPenalty("vk", tokenKey(accessToken));
        if (accountKey != null && !accountKey.isBlank()) {
            rateLimiter.clearPenalty("vk", accountKey);
        }
    }

    public static boolean tokenCoolingDown(SocialRateLimiter rateLimiter, String accessToken) {
        return tokenCoolingDown(rateLimiter, null, accessToken);
    }

    public static boolean tokenCoolingDown(
            SocialRateLimiter rateLimiter, RateLimitPenaltyStore penaltyStore, String accessToken) {
        Instant until = penaltyUntil(penaltyStore, tokenKey(accessToken));
        if (until != null && until.isAfter(Instant.now())) {
            return true;
        }
        if (rateLimiter == null) {
            return false;
        }
        until = rateLimiter.penaltyUntil("vk", tokenKey(accessToken));
        return until != null && until.isAfter(Instant.now());
    }

    public static Instant penaltyUntil(RateLimitPenaltyStore penaltyStore, String accountKey) {
        if (penaltyStore == null || accountKey == null || accountKey.isBlank()) {
            return null;
        }
        Instant until = penaltyStore.get(penaltyStoreKey(accountKey));
        if (until == null || !until.isAfter(Instant.now())) {
            return null;
        }
        return until;
    }

    private static void putPenalty(RateLimitPenaltyStore penaltyStore, String accountKey, Instant until) {
        if (penaltyStore == null || accountKey == null || accountKey.isBlank() || until == null) {
            return;
        }
        penaltyStore.put(penaltyStoreKey(accountKey), until);
    }

    private static void clearPenalty(RateLimitPenaltyStore penaltyStore, String accountKey) {
        if (penaltyStore == null || accountKey == null || accountKey.isBlank()) {
            return;
        }
        penaltyStore.remove(penaltyStoreKey(accountKey), null);
    }

    private static Duration positive(Duration value, Duration fallback) {
        if (value == null || value.isZero() || value.isNegative()) {
            return fallback;
        }
        return value;
    }
}
