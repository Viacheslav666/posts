package ru.posts.publisher.service;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.vk.VkSocialAdapter;

@Component
@ConditionalOnProperty(name = "posts.publisher.vk.access-probe-enabled", havingValue = "true")
final class VkRejectionProbe {
    private static final Logger log = LoggerFactory.getLogger(VkRejectionProbe.class);
    private final StringRedisTemplate redis;
    private final ChannelAccessResolver resolver;

    VkRejectionProbe(StringRedisTemplate redis, ChannelAccessResolver resolver) {
        this.redis = redis;
        this.resolver = resolver;
    }

    String inspect(ChannelContext ctx, VkSocialAdapter vk) {
        String fallback = "vk_auth_unconfirmed";
        if (ctx == null || ctx.socialAccountId() == null || ctx.tokenVersion() == null) return fallback;
        try {
            if (!resolver.sameGrant(ctx)) return fallback;
            String key = "posts:vk:auth-probe:" + ctx.socialAccountId() + ":" + ctx.tokenVersion();
            // At most one observation across all groups per minute. Never reuse another group's answer.
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, "1", Duration.ofMinutes(1)))) return fallback;
            var result = vk.inspectGroupAccess(ctx);
            if (!resolver.sameGrant(ctx)) return fallback;
            log.info("vk.auth.probe outcome={} tokenVersion={}", result, ctx.tokenVersion());
            if (result == VkSocialAdapter.GroupPostAccess.DENIED) return "vk_channel_blocked";
        } catch (RuntimeException ignored) {
            log.warn("vk.auth.probe outcome=unavailable");
        }
        return fallback;
    }
}
