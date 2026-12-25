package ru.posts.api.cover;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.cover.CoverDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.cover.CoverApplyService;
import ru.posts.cover.CoverTemplates;
import ru.posts.cover.model.CoverDocument;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkCoverConfigEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkCoverConfigRepository;

@Service
@Profile("!openapi")
@Transactional
public class CoverServiceImpl implements CoverService {

    private static final Set<Integer> INTERVALS = Set.of(1, 5, 15, 30, 60);

    private final WorkspaceAccessService access;
    private final VkCoverConfigRepository covers;
    private final ChannelRepository channels;
    private final CoverApplyService applyService;

    public CoverServiceImpl(
            WorkspaceAccessService access,
            VkCoverConfigRepository covers,
            ChannelRepository channels,
            CoverApplyService applyService) {
        this.access = access;
        this.covers = covers;
        this.channels = channels;
        this.applyService = applyService;
    }

    @Override
    @Transactional(readOnly = true)
    public CoverDtos.CoverConfigList list(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "automations.view");
        List<CoverDtos.CoverConfig> items = covers.findByWorkspaceIdOrderByUpdatedAtDesc(workspaceId).stream()
                .map(this::toDto)
                .toList();
        return new CoverDtos.CoverConfigList(items);
    }

    @Override
    public CoverDtos.CoverConfig create(UUID userId, CoverDtos.CoverConfigCreate request) {
        access.requirePermission(request.workspaceId(), userId, "automations.manage");
        ChannelEntity channel = requireVkChannel(request.channelId(), request.workspaceId());
        VkCoverConfigEntity entity = new VkCoverConfigEntity();
        entity.setWorkspaceId(request.workspaceId());
        entity.setChannelId(channel.getId());
        entity.setName(request.name().trim());
        entity.setEnabled(Boolean.TRUE.equals(request.enabled()));
        entity.setUpdateIntervalMinutes(normalizeInterval(request.updateIntervalMinutes()));
        entity.setBackgroundUrl(request.backgroundUrl());
        entity.setWidgetsJson(CoverDocument.fromMap(request.widgets()).toMap());
        Instant now = Instant.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        if (entity.isEnabled()) {
            entity.setNextRunAt(now);
        }
        return toDto(covers.save(entity));
    }

    @Override
    public CoverDtos.CoverConfig patch(UUID userId, UUID id, CoverDtos.CoverConfigPatch request) {
        VkCoverConfigEntity entity = requireCover(userId, id, "automations.manage");
        if (request.channelId() != null) {
            ChannelEntity channel = requireVkChannel(request.channelId(), entity.getWorkspaceId());
            entity.setChannelId(channel.getId());
        }
        if (request.name() != null && !request.name().isBlank()) {
            entity.setName(request.name().trim());
        }
        if (request.enabled() != null) {
            entity.setEnabled(request.enabled());
            if (request.enabled() && entity.getNextRunAt() == null) {
                entity.setNextRunAt(Instant.now());
            }
            if (!request.enabled()) {
                entity.setNextRunAt(null);
            }
        }
        if (request.updateIntervalMinutes() != null) {
            entity.setUpdateIntervalMinutes(normalizeInterval(request.updateIntervalMinutes()));
        }
        if (request.backgroundUrl() != null) {
            entity.setBackgroundUrl(request.backgroundUrl().isBlank() ? null : request.backgroundUrl());
        }
        if (request.widgets() != null) {
            entity.setWidgetsJson(CoverDocument.fromMap(request.widgets()).toMap());
        }
        entity.setUpdatedAt(Instant.now());
        return toDto(covers.save(entity));
    }

    @Override
    public void delete(UUID userId, UUID id) {
        VkCoverConfigEntity entity = requireCover(userId, id, "automations.manage");
        covers.delete(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] preview(UUID userId, UUID id) {
        VkCoverConfigEntity entity = requireCover(userId, id, "automations.view");
        return applyService.preview(entity);
    }

    @Override
    public CoverDtos.CoverPublishResult publish(UUID userId, UUID id) {
        VkCoverConfigEntity entity = requireCover(userId, id, "automations.manage");
        VkCoverConfigEntity saved = applyService.publishNow(entity);
        return new CoverDtos.CoverPublishResult(toDto(saved), saved.getLastStatus());
    }

    @Override
    @Transactional(readOnly = true)
    public CoverDtos.CoverTemplateList templates(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "automations.view");
        List<CoverDtos.CoverTemplate> items = CoverTemplates.all().stream()
                .map(row -> new CoverDtos.CoverTemplate(
                        String.valueOf(row.get("id")),
                        String.valueOf(row.get("name")),
                        String.valueOf(row.get("description")),
                        castMap(row.get("document"))))
                .toList();
        return new CoverDtos.CoverTemplateList(items);
    }

    private VkCoverConfigEntity requireCover(UUID userId, UUID id, String action) {
        VkCoverConfigEntity entity = covers.findById(id).orElseThrow(CoverServiceImpl::notFound);
        try {
            access.requirePermission(entity.getWorkspaceId(), userId, action);
        } catch (ApiException ex) {
            if (ex.getStatus() == HttpStatus.NOT_FOUND) {
                throw notFound();
            }
            throw ex;
        }
        return entity;
    }

    private ChannelEntity requireVkChannel(UUID channelId, UUID workspaceId) {
        ChannelEntity channel = channels.findByIdAndDeletedAtIsNull(channelId).orElseThrow(CoverServiceImpl::notFound);
        if (!workspaceId.equals(channel.getWorkspaceId()) || !"vk".equals(channel.getNetwork())) {
            throw notFound();
        }
        return channel;
    }

    private CoverDtos.CoverConfig toDto(VkCoverConfigEntity entity) {
        return new CoverDtos.CoverConfig(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getChannelId(),
                entity.getName(),
                entity.isEnabled(),
                entity.getUpdateIntervalMinutes(),
                entity.getBackgroundUrl(),
                entity.getWidgetsJson(),
                entity.getNextRunAt(),
                entity.getLastRenderedAt(),
                entity.getLastStatus(),
                entity.getLastError(),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }

    private static int normalizeInterval(Integer minutes) {
        int value = minutes == null ? 15 : minutes;
        if (!INTERVALS.contains(value)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Unsupported update interval");
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Cover not found");
    }
}
