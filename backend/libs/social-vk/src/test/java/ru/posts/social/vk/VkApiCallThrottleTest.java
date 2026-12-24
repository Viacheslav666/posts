package ru.posts.social.vk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.SocialApiException;

class VkApiCallThrottleTest {

    @Test
    void keyPrefersSocialAccountThenChannelThenExternalId() {
        UUID account = UUID.randomUUID();
        UUID channel = UUID.randomUUID();
        ChannelContext withAccount =
                new ChannelContext(null, channel, "vk-user:1", "t", Network.VK, null, null, null, account, Set.of());
        assertThat(VkApiCallThrottle.key(withAccount)).isEqualTo(account.toString());

        ChannelContext withChannel = new ChannelContext(null, channel, "-100", "t", Network.VK);
        assertThat(VkApiCallThrottle.key(withChannel)).isEqualTo(channel.toString());

        ChannelContext connect = new ChannelContext(null, null, "vk-user:42", null, Network.VK);
        assertThat(VkApiCallThrottle.key(connect)).isEqualTo("vk-user:42");

        assertThat(VkApiCallThrottle.key(null)).isEqualTo("vk-unscoped");
        assertThat(VkApiCallThrottle.key(new ChannelContext(null, null, "  ", null, Network.VK)))
                .isEqualTo("vk-unscoped");
    }

    @Test
    void beforeMethodAcquiresPerAccountAndDoesNotPassAChatKey() {
        UUID account = UUID.randomUUID();
        List<String> seen = new ArrayList<>();
        SocialRateLimiter limiter = (network, socialAccountId, externalChatId) -> {
            seen.add(network + "|" + socialAccountId + "|" + externalChatId);
            return RateLimitDecision.allow();
        };
        VkApiCallThrottle throttle = new VkApiCallThrottle(limiter);
        throttle.beforeMethod(
                new ChannelContext(null, UUID.randomUUID(), "-1", "t", Network.VK, null, null, null, account, Set.of()),
                "groups.get");

        assertThat(seen).containsExactly("vk|" + account + "|null");
    }

    @Test
    void deniedCallThrowsRateLimitedForThatMethod() {
        SocialRateLimiter limiter =
                (network, socialAccountId, externalChatId) -> RateLimitDecision.deny(Duration.ofMillis(400));
        VkApiCallThrottle throttle = new VkApiCallThrottle(limiter);
        ChannelContext ctx = new ChannelContext(null, UUID.randomUUID(), "-1", "t", Network.VK);

        assertThatThrownBy(() -> throttle.beforeMethod(ctx, "stories.save"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException social = (SocialApiException) ex;
                    assertThat(social.errorClass()).isEqualTo(ErrorClass.RATE_LIMITED);
                    assertThat(social.method()).contains("stories.save");
                    assertThat(social.retryAfter()).contains(Duration.ofMillis(400));
                    assertThat(social.reasonCode()).contains("local_rate_limited");
                });
    }
}
