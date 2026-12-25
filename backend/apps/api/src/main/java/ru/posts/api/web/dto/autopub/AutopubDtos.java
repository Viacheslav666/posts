package ru.posts.api.web.dto.autopub;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AutopubDtos {

    private AutopubDtos() {}

    @Schema(name = "AutopubModule")
    public record AutopubModule(
            String type,
            String title,
            String description,
            String icon,
            Map<String, Object> configSchema,
            String exampleText,
            List<String> exampleAttachments) {}

    @Schema(name = "AutopubModuleList")
    public record AutopubModuleList(List<AutopubModule> items) {}

    @Schema(name = "AutopubPreviewRequest")
    public record AutopubPreviewRequest(UUID workspaceId, UUID channelId, Map<String, Object> config) {}

    @Schema(name = "AutopubPreviewResponse")
    public record AutopubPreviewResponse(String text, List<String> attachments, Map<String, Object> poll) {}

    @Schema(name = "AutopubRule")
    public record AutopubRule(
            UUID id,
            UUID workspaceId,
            UUID channelId,
            String channelTitle,
            String moduleType,
            boolean enabled,
            String scheduleType,
            String scheduleTime,
            String scheduleTimezone,
            Integer intervalMinutes,
            Map<String, Object> config,
            Instant nextRunAt,
            Instant lastRunAt,
            String lastStatus,
            String lastError,
            Instant createdAt,
            Instant updatedAt) {}

    @Schema(name = "AutopubRuleList")
    public record AutopubRuleList(List<AutopubRule> items) {}

    @Schema(name = "AutopubRuleCreate")
    public record AutopubRuleCreate(
            @NotNull UUID workspaceId,
            @NotEmpty List<UUID> channelIds,
            @NotBlank String moduleType,
            Boolean enabled,
            String scheduleType,
            String scheduleTime,
            String scheduleTimezone,
            Integer intervalMinutes,
            Map<String, Object> config) {}

    @Schema(name = "AutopubRulePatch")
    public record AutopubRulePatch(
            Boolean enabled,
            String scheduleType,
            String scheduleTime,
            String scheduleTimezone,
            Integer intervalMinutes,
            Map<String, Object> config) {}

    @Schema(name = "AutopubRunResponse")
    public record AutopubRunResponse(AutopubRule rule) {}
}
