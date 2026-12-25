package ru.posts.cover;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.cover.model.CoverDocument;
import ru.posts.cover.render.CoverRenderer;
import ru.posts.cover.resolve.CoverWidgetResolver;
import ru.posts.cover.vk.CoverVkClient;
import ru.posts.cover.vk.CoverVkException;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkCoverConfigEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkCoverConfigRepository;

/** Renders due covers and uploads them to VK. Scheduler and manual publish share this path. */
public class CoverApplyService {

    private static final Logger log = LoggerFactory.getLogger(CoverApplyService.class);

    private final VkCoverConfigRepository covers;
    private final ChannelRepository channels;
    private final CoverRenderer renderer;
    private final CoverVkClient vkClient;
    private final CoverTokenResolver tokens;

    public CoverApplyService(
            VkCoverConfigRepository covers,
            ChannelRepository channels,
            CoverRenderer renderer,
            CoverVkClient vkClient,
            CoverTokenResolver tokens) {
        this.covers = covers;
        this.channels = channels;
        this.renderer = renderer;
        this.vkClient = vkClient;
        this.tokens = tokens;
    }

    public byte[] preview(VkCoverConfigEntity cover) {
        ChannelEntity channel =
                channels.findByIdAndDeletedAtIsNull(cover.getChannelId()).orElse(null);
        return renderer.renderPng(
                cover.getBackgroundUrl(), CoverDocument.fromMap(cover.getWidgetsJson()), context(channel));
    }

    @Transactional
    public VkCoverConfigEntity publishNow(VkCoverConfigEntity cover) {
        apply(cover);
        return covers.save(cover);
    }

    @Transactional
    public int applyDue(int limit) {
        List<VkCoverConfigEntity> due = covers.findDue(Instant.now());
        int processed = 0;
        for (VkCoverConfigEntity cover : due) {
            if (processed >= Math.max(1, limit)) {
                break;
            }
            apply(cover);
            covers.save(cover);
            processed++;
        }
        return processed;
    }

    void apply(VkCoverConfigEntity cover) {
        Instant now = Instant.now();
        ChannelEntity channel =
                channels.findByIdAndDeletedAtIsNull(cover.getChannelId()).orElse(null);
        try {
            if (channel == null || !"vk".equals(channel.getNetwork())) {
                throw new IllegalStateException("VK channel is required");
            }
            String token = tokens == null ? null : tokens.resolveUserToken(channel);
            if (token == null || token.isBlank()) {
                throw new IllegalStateException("VK token is missing");
            }
            byte[] png = renderer.renderPng(
                    cover.getBackgroundUrl(), CoverDocument.fromMap(cover.getWidgetsJson()), context(channel));
            vkClient.uploadCover(channel.getExternalId(), token, png);
            cover.setLastRenderedAt(now);
            cover.setLastStatus("ok");
            cover.setLastError(null);
            cover.setNextRunAt(now.plus(Duration.ofMinutes(Math.max(1, cover.getUpdateIntervalMinutes()))));
        } catch (CoverVkException ex) {
            Duration wait = ex.retryAfter() == null ? Duration.ofMinutes(5) : ex.retryAfter();
            cover.setLastStatus(ex.rateLimited() ? "rate_limited" : "error");
            cover.setLastError(trim(ex.getMessage()));
            cover.setNextRunAt(now.plus(wait));
            log.warn("cover apply VK error id={} code={} wait={}", cover.getId(), ex.errorCode(), wait);
        } catch (RuntimeException ex) {
            cover.setLastStatus("error");
            cover.setLastError(trim(ex.getMessage()));
            cover.setNextRunAt(now.plus(Duration.ofMinutes(Math.max(1, cover.getUpdateIntervalMinutes()))));
            log.warn("cover apply failed id={}: {}", cover.getId(), ex.getMessage());
        }
        cover.setUpdatedAt(now);
    }

    private CoverWidgetResolver.ResolveContext context(ChannelEntity channel) {
        String token = channel == null || tokens == null ? null : tokens.resolveUserToken(channel);
        String groupId = channel == null ? null : channel.getExternalId();
        String tz = channel == null || channel.getTimezone() == null ? "Europe/Moscow" : channel.getTimezone();
        return new CoverWidgetResolver.ResolveContext(groupId, token, tz, Instant.now());
    }

    private static String trim(String message) {
        if (message == null) {
            return null;
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
