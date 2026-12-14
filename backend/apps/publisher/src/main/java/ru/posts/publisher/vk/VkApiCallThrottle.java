package ru.posts.publisher.vk;

import java.time.Duration;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;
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
        RateLimitDecision decision = rateLimiter.tryAcquire("vk", key, null);
        if (decision.allowed()) {
            return;
        }
        Duration wait = decision.waitTime() == null ? Duration.ofSeconds(1) : decision.waitTime();
        throw new SocialApiException(
                ErrorClass.RATE_LIMITED, "VK rate limit", 429, wait, null, "6", method, null, "rate_limited");
    }

    static String key(ChannelContext ctx) {
        if (ctx != null && ctx.socialAccountId() != null) {
            return ctx.socialAccountId().toString();
        }
        if (ctx != null && ctx.channelId() != null) {
            return ctx.channelId().toString();
        }
        return "vk-unscoped";
    }
}
