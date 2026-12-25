package ru.posts.api.communitymessages;

import java.util.UUID;
import ru.posts.api.auth.ClientRequestContext;
import ru.posts.api.web.dto.auth.AuthDtos;
import ru.posts.api.web.dto.communitymessages.CommunityMessagesDtos;

public interface CommunityMessagesService {

    CommunityMessagesDtos.CommunityMessageConnectionList listCommunities(UUID userId, UUID workspaceId);

    CommunityMessagesDtos.CommunityMessageConnection connect(
            UUID userId,
            UUID workspaceId,
            CommunityMessagesDtos.ConnectCommunityMessagesRequest request,
            ClientRequestContext ctx);

    AuthDtos.MessageResponse disconnect(UUID userId, UUID workspaceId, UUID connectionId, ClientRequestContext ctx);

    CommunityMessagesDtos.CommunityMessagesOauthStartResponse startOauth(
            UUID userId, UUID workspaceId, CommunityMessagesDtos.CommunityMessagesOauthStartRequest request);

    CommunityMessagesDtos.CommunityMessageConnection finishOauth(
            UUID userId,
            UUID workspaceId,
            CommunityMessagesDtos.CommunityMessagesOauthCallbackRequest request,
            ClientRequestContext ctx);

    CommunityMessagesDtos.CommunityConversationList listConversations(
            UUID userId, UUID workspaceId, UUID connectionId, String filter, Integer offset, Integer count);

    CommunityMessagesDtos.CommunityChatHistory history(
            UUID userId, UUID workspaceId, UUID connectionId, long peerId, Integer offset, Integer count);

    CommunityMessagesDtos.SendCommunityMessageResponse send(
            UUID userId,
            UUID workspaceId,
            UUID connectionId,
            long peerId,
            CommunityMessagesDtos.SendCommunityMessageRequest request);

    AuthDtos.MessageResponse markRead(UUID userId, UUID workspaceId, UUID connectionId, long peerId);
}
