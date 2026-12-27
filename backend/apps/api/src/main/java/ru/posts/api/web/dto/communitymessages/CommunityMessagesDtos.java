package ru.posts.api.web.dto.communitymessages;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CommunityMessagesDtos {

    private CommunityMessagesDtos() {}

    @Schema(name = "CommunityMessageConnection")
    public record CommunityMessageConnection(
            UUID id,
            UUID workspaceId,
            long vkGroupId,
            String title,
            String screenName,
            String avatarUrl,
            String status,
            Instant createdAt,
            Instant updatedAt) {}

    @Schema(name = "CommunityMessageConnectionList")
    public record CommunityMessageConnectionList(List<CommunityMessageConnection> items, int unreadCount) {}

    @Schema(name = "ConnectCommunityMessagesRequest")
    public record ConnectCommunityMessagesRequest(
            @NotBlank @Size(max = 2048) @Schema(description = "VK community access token with messages permission")
                    String accessToken) {}

    @Schema(name = "CommunityMessagesOauthStartRequest")
    public record CommunityMessagesOauthStartRequest(
            @NotBlank @Size(max = 2048) String redirectUri,
            @Positive @Schema(description = "VK community id required for community OAuth in production")
                    Long vkGroupId,
            @Size(max = 15) @Schema(description = "VK community ids for one OAuth step. At most 15 groups.")
                    List<@Positive Long> vkGroupIds) {}

    @Schema(name = "CommunityMessagesOauthStartResponse")
    public record CommunityMessagesOauthStartResponse(String authorizationUrl, String state) {}

    @Schema(name = "CommunityMessagesOauthCallbackRequest")
    public record CommunityMessagesOauthCallbackRequest(
            @NotBlank String state,
            @NotBlank @Size(max = 2048) String accessToken,
            @Size(max = 15) @Schema(description = "Community access tokens returned by VK Implicit Flow, at most 15")
                    List<@NotBlank @Size(max = 2048) String> accessTokens) {}

    @Schema(name = "CommunityConversation")
    public record CommunityConversation(
            long peerId, String title, String avatarUrl, String lastMessage, Instant lastMessageAt, int unreadCount) {}

    @Schema(name = "CommunityConversationList")
    public record CommunityConversationList(List<CommunityConversation> items, int unreadCount, int totalCount) {}

    @Schema(name = "CommunityChatMessage")
    public record CommunityChatMessage(
            long id,
            long peerId,
            long fromId,
            boolean outgoing,
            String text,
            Instant sentAt,
            String senderName,
            String senderAvatarUrl) {}

    @Schema(name = "CommunityChatHistory")
    public record CommunityChatHistory(List<CommunityChatMessage> items, int totalCount) {}

    @Schema(name = "SendCommunityMessageRequest")
    public record SendCommunityMessageRequest(@NotBlank @Size(max = 4096) String text) {}

    @Schema(name = "SendCommunityMessageResponse")
    public record SendCommunityMessageResponse(long messageId, long peerId) {}
}
