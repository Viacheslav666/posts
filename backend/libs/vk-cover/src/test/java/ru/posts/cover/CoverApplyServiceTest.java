package ru.posts.cover;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.cover.render.CoverRenderer;
import ru.posts.cover.vk.CoverVkClient;
import ru.posts.cover.vk.CoverVkException;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkCoverConfigEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkCoverConfigRepository;

class CoverApplyServiceTest {

    @Test
    void applyDueRendersAndUploadsEnabledCover() {
        VkCoverConfigRepository covers = mock(VkCoverConfigRepository.class);
        ChannelRepository channels = mock(ChannelRepository.class);
        CoverRenderer renderer = mock(CoverRenderer.class);
        CoverVkClient vk = mock(CoverVkClient.class);
        CoverTokenResolver tokens = mock(CoverTokenResolver.class);

        UUID channelId = UUID.randomUUID();
        VkCoverConfigEntity cover = new VkCoverConfigEntity();
        cover.setId(UUID.randomUUID());
        cover.setChannelId(channelId);
        cover.setEnabled(true);
        cover.setUpdateIntervalMinutes(15);
        cover.setWidgetsJson(Map.of("widgets", List.of()));

        ChannelEntity channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setNetwork("vk");
        channel.setExternalId("-123");
        channel.setTimezone("Europe/Moscow");

        when(covers.findDue(any())).thenReturn(List.of(cover));
        when(channels.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(tokens.resolveUserToken(channel)).thenReturn("vk-token");
        when(renderer.renderPng(any(), any(), any())).thenReturn(new byte[] {1, 2, 3});
        when(covers.save(cover)).thenReturn(cover);

        CoverApplyService service = new CoverApplyService(covers, channels, renderer, vk, tokens);
        int processed = service.applyDue(5);

        assertThat(processed).isEqualTo(1);
        verify(vk).uploadCover("-123", "vk-token", new byte[] {1, 2, 3});
        assertThat(cover.getLastStatus()).isEqualTo("ok");
        assertThat(cover.getNextRunAt()).isAfter(Instant.now().minusSeconds(5));
    }

    @Test
    void rateLimitSetsCooldownWithoutImmediateRetry() {
        VkCoverConfigRepository covers = mock(VkCoverConfigRepository.class);
        ChannelRepository channels = mock(ChannelRepository.class);
        CoverRenderer renderer = mock(CoverRenderer.class);
        CoverVkClient vk = mock(CoverVkClient.class);
        CoverTokenResolver tokens = mock(CoverTokenResolver.class);

        UUID channelId = UUID.randomUUID();
        VkCoverConfigEntity cover = new VkCoverConfigEntity();
        cover.setId(UUID.randomUUID());
        cover.setChannelId(channelId);
        cover.setEnabled(true);
        cover.setUpdateIntervalMinutes(1);
        cover.setWidgetsJson(Map.of("widgets", List.of()));

        ChannelEntity channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setNetwork("vk");
        channel.setExternalId("55");

        when(covers.findDue(any())).thenReturn(List.of(cover));
        when(channels.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(tokens.resolveUserToken(channel)).thenReturn("vk-token");
        when(renderer.renderPng(any(), any(), any())).thenReturn(new byte[] {9});
        org.mockito.Mockito.doThrow(new CoverVkException("too many", 29, CoverVkException.retryAfterFor(29), true))
                .when(vk)
                .uploadCover(any(), any(), any());
        when(covers.save(cover)).thenReturn(cover);

        CoverApplyService service = new CoverApplyService(covers, channels, renderer, vk, tokens);
        service.applyDue(5);

        assertThat(cover.getLastStatus()).isEqualTo("rate_limited");
        assertThat(cover.getNextRunAt()).isAfter(Instant.now().plusSeconds(10 * 60));
        verify(vk).uploadCover(any(), any(), any());
        verify(covers).save(cover);
        verify(vk, never()).groupStats(any(), any());
    }
}
