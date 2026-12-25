package ru.posts.grabber.fetch;

import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.ratelimit.RateLimitPenaltyStore;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.ratelimit.VkRateLimitCooldown;
import ru.posts.ratelimit.config.VkRateLimitCooldownProperties;

/** Persists grabber VK cooldown pauses and shares the per-token block with other VK jobs. */
@Service
@Profile("!openapi")
public class GrabberVkRateLimitPauseService {

    private final VkRateLimitCooldownProperties properties;
    private final SocialRateLimiter rateLimiter;
    private final RateLimitPenaltyStore penaltyStore;

    public GrabberVkRateLimitPauseService() {
        this(new VkRateLimitCooldownProperties(), null, null);
    }

    @Autowired
    public GrabberVkRateLimitPauseService(
            ObjectProvider<VkRateLimitCooldownProperties> properties,
            ObjectProvider<SocialRateLimiter> rateLimiter,
            ObjectProvider<RateLimitPenaltyStore> penaltyStore) {
        this(
                properties == null || properties.getIfAvailable() == null
                        ? new VkRateLimitCooldownProperties()
                        : properties.getIfAvailable(),
                rateLimiter == null ? null : rateLimiter.getIfAvailable(),
                penaltyStore == null ? null : penaltyStore.getIfAvailable());
    }

    public GrabberVkRateLimitPauseService(VkRateLimitCooldownProperties properties, SocialRateLimiter rateLimiter) {
        this(properties, rateLimiter, null);
    }

    public GrabberVkRateLimitPauseService(
            VkRateLimitCooldownProperties properties,
            SocialRateLimiter rateLimiter,
            RateLimitPenaltyStore penaltyStore) {
        this.properties = properties == null ? new VkRateLimitCooldownProperties() : properties;
        this.rateLimiter = rateLimiter;
        this.penaltyStore = penaltyStore;
    }

    public boolean isPaused(AutomationRuleEntity rule, Instant now) {
        return rule != null && rule.isRateLimitPaused(now);
    }

    public boolean clearIfExpired(AutomationRuleEntity rule, Instant now) {
        if (rule == null || rule.getRateLimitPausedUntil() == null) {
            return false;
        }
        if (rule.getRateLimitPausedUntil().isAfter(now)) {
            return false;
        }
        rule.clearRateLimitPause();
        rule.setUpdatedAt(now);
        return true;
    }

    public boolean syncFromTokenCooldown(AutomationRuleEntity rule, String accessToken, Instant now) {
        if (rule == null || accessToken == null || accessToken.isBlank()) {
            return false;
        }
        Instant until = VkRateLimitCooldown.penaltyUntil(penaltyStore, VkRateLimitCooldown.tokenKey(accessToken));
        if (until == null || !until.isAfter(now)) {
            until = VkRateLimitCooldown.penaltyUntil(penaltyStore, GrabberVkRateLimit.accountKey(accessToken));
        }
        if ((until == null || !until.isAfter(now)) && rateLimiter != null) {
            until = rateLimiter.penaltyUntil("vk", VkRateLimitCooldown.tokenKey(accessToken));
        }
        if ((until == null || !until.isAfter(now)) && rateLimiter != null) {
            until = rateLimiter.penaltyUntil("vk", GrabberVkRateLimit.accountKey(accessToken));
        }
        if (until == null || !until.isAfter(now)) {
            return false;
        }
        if (rule.getRateLimitPausedUntil() != null
                && !rule.getRateLimitPausedUntil().isBefore(until)) {
            return true;
        }
        int code = rule.getRateLimitLastCode() == null
                ? VkRateLimitCooldown.RATE_LIMIT_REACHED
                : rule.getRateLimitLastCode();
        rule.setRateLimitPausedUntil(until);
        rule.setRateLimitPauseReason(VkRateLimitCooldown.russianReason(code, until, properties));
        rule.setNextRunAt(until);
        rule.setUpdatedAt(now);
        return true;
    }

    public boolean applyIfNeeded(AutomationRuleEntity rule, String accessToken, Integer errorCode, Instant now) {
        if (rule == null || errorCode == null || !VkRateLimitCooldown.isVkRateLimit(errorCode)) {
            return false;
        }
        int consecutive = nextConsecutive(rule, errorCode);
        rule.setRateLimitConsecutiveHits(consecutive);
        rule.setRateLimitLastCode(errorCode);
        if (!VkRateLimitCooldown.shouldPauseRule(errorCode, consecutive, properties)) {
            return false;
        }
        Duration pause = VkRateLimitCooldown.pauseFor(errorCode, consecutive, properties);
        Instant until = now.plus(pause);
        rule.setRateLimitPausedUntil(until);
        rule.setRateLimitPauseReason(VkRateLimitCooldown.russianReason(errorCode, until, properties));
        rule.setNextRunAt(until);
        rule.setUpdatedAt(now);
        VkRateLimitCooldown.applyTokenCooldown(
                rateLimiter, penaltyStore, accessToken, GrabberVkRateLimit.accountKey(accessToken), pause);
        return true;
    }

    public void noteSuccess(AutomationRuleEntity rule) {
        if (rule == null) {
            return;
        }
        rule.setRateLimitConsecutiveHits(0);
        rule.setRateLimitLastCode(null);
        rule.clearRateLimitPause();
    }

    public void clearManual(AutomationRuleEntity rule, String accessToken, Instant now) {
        if (rule == null) {
            return;
        }
        rule.clearRateLimitPause();
        rule.setRateLimitConsecutiveHits(0);
        rule.setRateLimitLastCode(null);
        rule.setUpdatedAt(now);
        VkRateLimitCooldown.clearTokenCooldown(
                rateLimiter, penaltyStore, accessToken, GrabberVkRateLimit.accountKey(accessToken));
    }

    private static int nextConsecutive(AutomationRuleEntity rule, int errorCode) {
        Integer last = rule.getRateLimitLastCode();
        if (last != null && last == errorCode) {
            return Math.max(1, rule.getRateLimitConsecutiveHits() + 1);
        }
        return 1;
    }
}
