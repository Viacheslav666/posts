package ru.posts.api.cover;

import java.util.UUID;
import ru.posts.api.web.dto.cover.CoverDtos;

public interface CoverService {

    CoverDtos.CoverConfigList list(UUID userId, UUID workspaceId);

    CoverDtos.CoverConfig create(UUID userId, CoverDtos.CoverConfigCreate request);

    CoverDtos.CoverConfig patch(UUID userId, UUID id, CoverDtos.CoverConfigPatch request);

    void delete(UUID userId, UUID id);

    byte[] preview(UUID userId, UUID id);

    CoverDtos.CoverPublishResult publish(UUID userId, UUID id);

    CoverDtos.CoverTemplateList templates(UUID userId, UUID workspaceId);
}
