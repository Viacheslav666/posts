package ru.posts.api.web.dto.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ru.posts.api.web.dto.common.ApiEnums;

public final class ChannelDtos {

    private ChannelDtos() {}

    @Schema(name = "Channel")
    public record Channel(
            UUID id,
            UUID workspaceId,
            UUID projectId,
            ApiEnums.Network network,
            String externalId,
            ApiEnums.ChannelType type,
            @Schema(example = "Новости бренда") String title,
            String avatarUrl,
            String username,
            ApiEnums.ChannelStatus status,
            String statusReason,
            String timezone,
            Map<String, Object> capabilities,
            Instant createdAt,
            @Schema(description = "VK stories connect status; OK does not require a separate connect")
                    ApiEnums.StoryConnectionStatus storyConnectionStatus,
            @Schema(nullable = true) Instant storyConnectedAt,
            @Schema(nullable = true) String storyConnectionError,
            @Schema(description = "Telegram forum topic id (message_thread_id)", nullable = true) String threadId,
            @Schema(description = "True when a custom bot token is configured for this channel") boolean customBotToken,
            UUID socialAccountId) {}

    @Schema(name = "StoryConnection")
    public record StoryConnection(
            UUID channelId,
            ApiEnums.Network network,
            ApiEnums.StoryConnectionStatus status,
            @Schema(nullable = true) String authorizationUrl,
            @Schema(nullable = true) Instant connectedAt,
            @Schema(nullable = true) String error) {}

    @Schema(name = "StartStoryConnectionRequest")
    public record StartStoryConnectionRequest(
            @Schema(description = "When true (local/emulator), mark stories connection ready without OAuth redirect")
                    Boolean confirmReady) {}

    @Schema(name = "ChannelConnectStartResponse")
    public record ChannelConnectStartResponse(
            @Schema(example = "https://oauth.example/...") String authorizationUrl,
            String state,
            @Schema(description = "Bot deep-link for tg/max when applicable", nullable = true) String botInviteUrl) {}

    @Schema(name = "ChannelCheckResponse")
    public record ChannelCheckResponse(
            UUID channelId,
            ApiEnums.ChannelStatus status,
            String statusReason,
            Instant checkedAt,
            @Schema(nullable = true) ChannelDiagnostics diagnostics) {

        public ChannelCheckResponse(
                UUID channelId, ApiEnums.ChannelStatus status, String statusReason, Instant checkedAt) {
            this(channelId, status, statusReason, checkedAt, null);
        }
    }

    @Schema(name = "ChannelPermissionCheck")
    public record ChannelPermissionCheck(
            String scope,
            boolean requiredForText,
            boolean granted,
            String note,
            @Schema(description = "granted, lost_after_refresh, not_requested, unconfirmed or missing") String status,
            @Schema(description = "Human-readable Russian status for the permissions table") String statusLabel) {

        public ChannelPermissionCheck(String scope, boolean requiredForText, boolean granted, String note) {
            this(
                    scope,
                    requiredForText,
                    granted,
                    note,
                    granted ? "granted" : "missing",
                    granted ? "выдано" : "не выдано");
        }
    }

    @Schema(name = "ChannelDiagnostics")
    public record ChannelDiagnostics(
            String connectionStatus,
            List<ChannelPermissionCheck> permissions,
            String publishingAvailability,
            @Schema(nullable = true) Instant lastSuccessfulPublicationAt,
            @Schema(nullable = true) String lastError,
            String verifiedSummary,
            boolean reauthRecommended,
            boolean photoProbeRan,
            @Schema(nullable = true) String connectionState,
            @Schema(nullable = true) String connectionStateLabel,
            @Schema(nullable = true) Instant lastRefreshAt,
            @Schema(nullable = true) Instant tokenExpiresAt,
            @Schema(nullable = true) Integer linkedGroupCount,
            @Schema(nullable = true) Integer waitingPermissionsCount,
            @Schema(nullable = true) Integer overdueWaitingCount,
            @Schema(nullable = true) Boolean canResumePublications,
            @Schema(nullable = true) String errorExplanation) {

        public ChannelDiagnostics(
                String connectionStatus,
                List<ChannelPermissionCheck> permissions,
                String publishingAvailability,
                Instant lastSuccessfulPublicationAt,
                String lastError,
                String verifiedSummary,
                boolean reauthRecommended,
                boolean photoProbeRan) {
            this(
                    connectionStatus,
                    permissions,
                    publishingAvailability,
                    lastSuccessfulPublicationAt,
                    lastError,
                    verifiedSummary,
                    reauthRecommended,
                    photoProbeRan,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
    }

    @Schema(name = "VkAccountConnection")
    public record VkAccountConnection(
            UUID accountId,
            @Schema(nullable = true) String displayName,
            String connectionState,
            String connectionStateLabel,
            @Schema(nullable = true) Instant lastRefreshAt,
            @Schema(nullable = true) Instant tokenExpiresAt,
            int linkedGroupCount,
            int waitingPermissionsCount,
            int overdueWaitingCount,
            boolean scopesConfirmed,
            boolean publishingPaused,
            boolean canResumePublications,
            boolean reauthRecommended,
            @Schema(nullable = true) String errorExplanation,
            @Schema(nullable = true) String lastError,
            List<ChannelPermissionCheck> permissions) {}

    @Schema(name = "VkConnectionDiagnostics")
    public record VkConnectionDiagnostics(UUID workspaceId, List<VkAccountConnection> accounts) {}

    @Schema(name = "ResumeVkPublicationsRequest")
    public record ResumeVkPublicationsRequest(
            @Schema(nullable = true) UUID accountId,
            @Schema(description = "Must be true when overdue waiting publications exist") Boolean confirmOverdue) {}

    @Schema(name = "ResumeVkPublicationsResponse")
    public record ResumeVkPublicationsResponse(
            int resumedCount,
            int overdueCount,
            boolean confirmationRequired,
            String message,
            VkConnectionDiagnostics diagnostics) {}

    @Schema(name = "ChannelSet")
    public record ChannelSet(
            UUID id, UUID workspaceId, @Schema(example = "Утренние посты") String name, List<UUID> channelIds) {}

    @Schema(name = "CreateChannelSetRequest")
    public record CreateChannelSetRequest(
            @NotBlank @Size(min = 1, max = 120) String name, @NotEmpty @Size(max = 50) List<UUID> channelIds) {}

    @Schema(name = "UpdateChannelSetRequest")
    public record UpdateChannelSetRequest(
            @Size(min = 1, max = 120) String name, @Size(max = 50) List<UUID> channelIds) {}

    @Schema(name = "UpdateChannelRequest")
    public record UpdateChannelRequest(
            UUID projectId,
            @Schema(example = "Europe/Moscow") String timezone,
            @Schema(description = "Telegram forum topic id (message_thread_id)", nullable = true) String threadId,
            @Schema(
                            description =
                                    "Optional custom Telegram/Max bot token (business.max.ru / BotFather); sealed at rest",
                            nullable = true)
                    String botToken) {}

    @Schema(
            name = "ChannelConnectCallbackRequest",
            description = "OAuth callback (VK/OK) or bot-flow confirm (TG/Max). For OAuth provide code+state; "
                    + "for bot flows provide username and/or forwardedMessage/chatId (US-3.2/3.4).")
    public record ChannelConnectCallbackRequest(
            @Schema(description = "OAuth authorization code (VK/OK)") String code,
            @Schema(description = "OAuth state (VK/OK)") String state,
            @Schema(description = "Workspace for connect; may be omitted for VK static redirect — resolved from state")
                    UUID workspaceId,
            UUID projectId,
            @Schema(description = "VK ID device_id from redirect (required for VK ID channel connect)") String deviceId,
            @Schema(description = "Telegram/Max channel or chat @username", example = "@brand_news") String username,
            @Schema(description = "External chat/channel id when known") String chatId,
            @Schema(description = "Forwarded message reference for bot attach flows")
                    ForwardedMessageRef forwardedMessage,
            @Schema(description = "Optional custom bot token (Telegram BotFather or Max business.max.ru)")
                    String botToken,
            @Schema(description = "Telegram forum topic id (message_thread_id)", example = "42") String threadId) {}

    @Schema(name = "ForwardedMessageRef")
    public record ForwardedMessageRef(
            @Schema(example = "-1001234567890") String chatId, @Schema(example = "42") String messageId) {}

    @Schema(
            name = "ChannelConnectConfirmRequest",
            description = "Dedicated bot-flow confirm for Telegram/Max after the bot is added as admin")
    public record ChannelConnectConfirmRequest(
            @NotNull UUID workspaceId,
            UUID projectId,
            @Schema(example = "@brand_news") String username,
            String chatId,
            ForwardedMessageRef forwardedMessage,
            @Schema(description = "Optional custom bot token (Telegram BotFather or Max business.max.ru)")
                    String botToken,
            @Schema(description = "Telegram forum topic id (message_thread_id)", example = "42") String threadId) {}
}
