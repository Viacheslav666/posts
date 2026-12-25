package ru.posts.api.web.dto.bots;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VkBotDtos {

    private VkBotDtos() {}

    @Schema(name = "VkBotType")
    public record VkBotType(
            String id,
            String title,
            String description,
            boolean combinable,
            boolean keyboardBadge,
            List<String> eventTypes,
            Map<String, Object> defaultConfig) {}

    @Schema(name = "VkBotTypeList")
    public record VkBotTypeList(List<VkBotType> items) {}

    @Schema(name = "VkBotConfig")
    public record VkBotConfig(
            UUID id,
            UUID workspaceId,
            UUID channelId,
            String channelTitle,
            String botType,
            String botTitle,
            boolean enabled,
            Map<String, Object> config,
            boolean hasCommunityToken,
            String confirmationCode,
            String webhookUrl,
            Instant lastEventAt,
            String lastError,
            Instant createdAt,
            Instant updatedAt) {}

    @Schema(name = "VkBotConfigList")
    public record VkBotConfigList(List<VkBotConfig> items) {}

    @Schema(name = "VkBotConfigCreate")
    public record VkBotConfigCreate(
            @NotNull UUID workspaceId,
            @NotNull UUID channelId,
            @NotBlank @Size(max = 64) String botType,
            Boolean enabled,
            Map<String, Object> config,
            @Size(max = 512) String communityToken) {}

    @Schema(name = "VkBotConfigPatch")
    public record VkBotConfigPatch(
            Boolean enabled, Map<String, Object> config, @Size(max = 512) String communityToken) {}

    @Schema(name = "VkBotEventLog")
    public record VkBotEventLog(
            UUID id,
            UUID configId,
            String eventId,
            String eventType,
            String botType,
            String status,
            String message,
            Instant createdAt) {}

    @Schema(name = "VkBotEventLogList")
    public record VkBotEventLogList(List<VkBotEventLog> items) {}
}
