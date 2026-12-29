package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.Network;
import ru.posts.social.vk.VkSocialAdapter;

class VkRejectionProbeTest {
    @Test
    @SuppressWarnings("unchecked")
    void ignoresStaleResultAndDoesNotReuseAnotherGroupsDenial() {
        var redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> operations = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(operations);
        var resolver = mock(ChannelAccessResolver.class);
        var adapter = mock(VkSocialAdapter.class);
        var probe = new VkRejectionProbe(redis, resolver);
        UUID account = UUID.randomUUID();
        var first = new ChannelContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "-10",
                "test",
                Network.VK,
                null,
                "group",
                "active",
                account,
                Set.of("wall"),
                3);
        var other = new ChannelContext(
                first.workspaceId(),
                UUID.randomUUID(),
                "-20",
                "test",
                Network.VK,
                null,
                "group",
                "active",
                account,
                Set.of("wall"),
                3);
        when(operations.setIfAbsent("posts:vk:auth-probe:" + account + ":3", "1", Duration.ofMinutes(1)))
                .thenReturn(true, false, true);
        when(resolver.sameGrant(first)).thenReturn(true, true, true, false);
        when(resolver.sameGrant(other)).thenReturn(true);
        when(adapter.inspectGroupAccess(first)).thenReturn(VkSocialAdapter.GroupPostAccess.DENIED);
        assertThat(probe.inspect(first, adapter)).isEqualTo("vk_channel_blocked");
        assertThat(probe.inspect(other, adapter)).isEqualTo("vk_auth_unconfirmed");
        assertThat(probe.inspect(first, adapter)).isEqualTo("vk_auth_unconfirmed");
        verify(adapter, never()).inspectGroupAccess(other);
    }
}
