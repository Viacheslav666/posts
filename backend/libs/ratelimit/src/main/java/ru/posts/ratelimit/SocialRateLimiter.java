package ru.posts.ratelimit;

import java.time.Duration;
import java.time.Instant;

/**
 * Distributed (Bucket4j/Redis) rate limiter for social API calls with local Resilience4j fallback.
 */
public interface SocialRateLimiter {

    RateLimitDecision tryAcquire(String network, String socialAccountId, String externalChatId);

    /**
     * AIMD penalty after 429 / flood control (02-backend.md §5.4). Temporarily blocks token/chat
     * keys for at least {@code blockFor} (VK flood → up to 1 h).
     */
    default void penalize(String network, String socialAccountId, String externalChatId, Duration blockFor) {
        // no-op for allow-all / tests
    }

    /** Active penalty deadline for this key, or {@code null} when the key is free. */
    default Instant penaltyUntil(String network, String socialAccountId) {
        return null;
    }

    /** Drops a penalty so a user can resume a VK token before the cooldown ends. */
    default void clearPenalty(String network, String socialAccountId) {
        // no-op for allow-all / tests
    }
}
