package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.auth.ClientRequestContexts;
import ru.posts.api.communitymessages.CommunityMessagesService;
import ru.posts.api.web.dto.auth.AuthDtos;
import ru.posts.api.web.dto.communitymessages.CommunityMessagesDtos;
import ru.posts.security.auth.SecurityAuthSupport;

@RestController
@Validated
@Profile("!openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "CommunityMessages", description = "VK community messages inbox")
@OpenApiResponses
public class CommunityMessagesController {

    private final CommunityMessagesService communityMessagesService;

    public CommunityMessagesController(CommunityMessagesService communityMessagesService) {
        this.communityMessagesService = communityMessagesService;
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities")
    @Operation(operationId = "communityMessagesCommunitiesList", summary = "List VK communities connected for messages")
    public CommunityMessagesDtos.CommunityMessageConnectionList listCommunities(@PathVariable UUID workspaceId) {
        return communityMessagesService.listCommunities(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "communityMessagesCommunitiesConnect",
            summary = "Connect a VK community for messages with a community access token")
    public CommunityMessagesDtos.CommunityMessageConnection connect(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CommunityMessagesDtos.ConnectCommunityMessagesRequest request,
            HttpServletRequest httpRequest) {
        return communityMessagesService.connect(
                SecurityAuthSupport.requirePrincipal().userId(),
                workspaceId,
                request,
                ClientRequestContexts.from(httpRequest));
    }

    @DeleteMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}")
    @Operation(operationId = "communityMessagesCommunitiesDisconnect", summary = "Disconnect a VK community inbox")
    public AuthDtos.MessageResponse disconnect(
            @PathVariable UUID workspaceId, @PathVariable UUID connectionId, HttpServletRequest httpRequest) {
        return communityMessagesService.disconnect(
                SecurityAuthSupport.requirePrincipal().userId(),
                workspaceId,
                connectionId,
                ClientRequestContexts.from(httpRequest));
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/community-messages/oauth/start")
    @Operation(operationId = "communityMessagesOauthStart", summary = "Start VK community OAuth for messages")
    public CommunityMessagesDtos.CommunityMessagesOauthStartResponse startOauth(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CommunityMessagesDtos.CommunityMessagesOauthStartRequest request) {
        return communityMessagesService.startOauth(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/community-messages/oauth/callback")
    @Operation(operationId = "communityMessagesOauthCallback", summary = "Finish VK community OAuth for messages")
    public CommunityMessagesDtos.CommunityMessageConnection finishOauth(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CommunityMessagesDtos.CommunityMessagesOauthCallbackRequest request,
            HttpServletRequest httpRequest) {
        return communityMessagesService.finishOauth(
                SecurityAuthSupport.requirePrincipal().userId(),
                workspaceId,
                request,
                ClientRequestContexts.from(httpRequest));
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations")
    @Operation(operationId = "communityMessagesConversationsList", summary = "List community conversations")
    public CommunityMessagesDtos.CommunityConversationList conversations(
            @PathVariable UUID workspaceId,
            @PathVariable UUID connectionId,
            @RequestParam(required = false, defaultValue = "all") String filter,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) Integer count) {
        return communityMessagesService.listConversations(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId, connectionId, filter, offset, count);
    }

    @GetMapping(
            "/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/messages")
    @Operation(operationId = "communityMessagesHistory", summary = "Get community conversation history")
    public CommunityMessagesDtos.CommunityChatHistory history(
            @PathVariable UUID workspaceId,
            @PathVariable UUID connectionId,
            @PathVariable long peerId,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) Integer count) {
        return communityMessagesService.history(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId, connectionId, peerId, offset, count);
    }

    @PostMapping(
            "/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/messages")
    @Operation(operationId = "communityMessagesSend", summary = "Send a reply in a community conversation")
    public CommunityMessagesDtos.SendCommunityMessageResponse send(
            @PathVariable UUID workspaceId,
            @PathVariable UUID connectionId,
            @PathVariable long peerId,
            @Valid @RequestBody CommunityMessagesDtos.SendCommunityMessageRequest request) {
        return communityMessagesService.send(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId, connectionId, peerId, request);
    }

    @PostMapping(
            "/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/read")
    @Operation(operationId = "communityMessagesMarkRead", summary = "Mark a community conversation as read")
    public AuthDtos.MessageResponse markRead(
            @PathVariable UUID workspaceId, @PathVariable UUID connectionId, @PathVariable long peerId) {
        return communityMessagesService.markRead(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId, connectionId, peerId);
    }
}
