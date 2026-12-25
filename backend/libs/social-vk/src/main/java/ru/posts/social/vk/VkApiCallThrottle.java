package ru.posts.social.vk;

import java.time.Duration;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.ratelimit.VkRateLimitCooldown;
import ru.posts.social.api.ApiCallThrottle;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

/**
 * One permit per VK API method call, keyed by the user token's social account (3 req/s). Upload
 * POSTs to VK upload hosts do not go through this throttle.
 */
public final class VkApiCallThrottle implements ApiCallThrottle {

    private final SocialRateLimiter rateLimiter;

    public VkApiCallThrottle(SocialRateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    public void beforeMethod(ChannelContext ctx, String method) {
        String key = key(ctx);
        if (ctx != null && VkRateLimitCooldown.tokenCoolingDown(rateLimiter, ctx.accessToken())) {
            throw new SocialApiException(
                    ErrorClass.RATE_LIMITED,
                    "VK rate limit",
                    429,
                    Duration.ofMinutes(1),
                    null,
                    "29",
                    method,
                    null,
                    "local_rate_limited");
        }
        RateLimitDecision decision = rateLimiter.tryAcquire("vk", key, null);
        if (decision.allowed()) {
            return;
        }
        Duration wait = decision.waitTime() == null ? Duration.ofSeconds(1) : decision.waitTime();
        throw new SocialApiException(
                ErrorClass.RATE_LIMITED, "VK rate limit", 429, wait, null, "6", method, null, "local_rate_limited");
    }

    /** Shares a #9/#29 cooldown with grabber and other jobs that use the same VK token. */
    public void penalizeIfHardCooldown(ChannelContext ctx, int code) {
        java.time.Duration pause = VkRateLimitCooldown.pauseFor(code, 1, null);
        if (pause == null || pause.isZero() || pause.isNegative()) {
            return;
        }
        String token = ctx == null ? null : ctx.accessToken();
        VkRateLimitCooldown.applyTokenCooldown(rateLimiter, token, key(ctx), pause);
    }

    /**
     * Account id, else channel id, else an explicit external key (connect, before the account row
     * exists). Never the network name, so two tokens do not share one bucket.
     */
    static String key(ChannelContext ctx) {
        if (ctx != null && ctx.socialAccountId() != null) {
            return ctx.socialAccountId().toString();
        }
        if (ctx != null && ctx.channelId() != null) {
            return ctx.channelId().toString();
        }
        if (ctx != null && ctx.externalId() != null && !ctx.externalId().isBlank()) {
            return ctx.externalId();
        }
        return "vk-unscoped";
    }
}
