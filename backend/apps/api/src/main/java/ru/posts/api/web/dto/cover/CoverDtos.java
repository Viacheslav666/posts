package ru.posts.api.web.dto.cover;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class CoverDtos {

    private CoverDtos() {}

    @Schema(name = "CoverConfig")
    public record CoverConfig(
            UUID id,
            UUID workspaceId,
            UUID channelId,
            String name,
            boolean enabled,
            int updateIntervalMinutes,
            String backgroundUrl,
            Map<String, Object> widgets,
            Instant nextRunAt,
            Instant lastRenderedAt,
            String lastStatus,
            String lastError,
            Instant createdAt,
            Instant updatedAt) {}

    @Schema(name = "CoverConfigList")
    public record CoverConfigList(List<CoverConfig> items) {}

    @Schema(name = "CoverConfigCreate")
    public record CoverConfigCreate(
            @NotNull UUID workspaceId,
            @NotNull UUID channelId,
            @NotBlank @Size(max = 200) String name,
            Boolean enabled,
            @Min(1) @Max(60) Integer updateIntervalMinutes,
            String backgroundUrl,
            Map<String, Object> widgets) {}

    @Schema(name = "CoverConfigPatch")
    public record CoverConfigPatch(
            UUID channelId,
            @Size(max = 200) String name,
            Boolean enabled,
            Integer updateIntervalMinutes,
            String backgroundUrl,
            Map<String, Object> widgets) {}

    @Schema(name = "CoverTemplate")
    public record CoverTemplate(String id, String name, String description, Map<String, Object> document) {}

    @Schema(name = "CoverTemplateList")
    public record CoverTemplateList(List<CoverTemplate> items) {}

    @Schema(name = "CoverPublishResult")
    public record CoverPublishResult(CoverConfig cover, String status) {}
}
