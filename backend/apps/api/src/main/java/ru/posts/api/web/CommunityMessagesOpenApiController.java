package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.error.NotImplementedException;
import ru.posts.api.web.dto.auth.AuthDtos;
import ru.posts.api.web.dto.communitymessages.CommunityMessagesDtos;

@RestController
@Profile("openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "CommunityMessages", description = "VK community messages inbox")
@OpenApiResponses
public class CommunityMessagesOpenApiController {

    @GetMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities")
    @Operation(operationId = "communityMessagesCommunitiesList", summary = "List VK communities connected for messages")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(
                            schema =
                                    @Schema(
                                            implementation =
                                                    CommunityMessagesDtos.CommunityMessageConnectionList.class)))
    public CommunityMessagesDtos.CommunityMessageConnectionList listCommunities(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "communityMessagesCommunitiesConnect",
            summary = "Connect a VK community for messages with a community access token")
    @ApiResponse(
            responseCode = "201",
            description = "Connected",
            content =
                    @Content(schema = @Schema(implementation = CommunityMessagesDtos.CommunityMessageConnection.class)))
    public CommunityMessagesDtos.CommunityMessageConnection connect(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CommunityMessagesDtos.ConnectCommunityMessagesRequest request) {
        throw new NotImplementedException("openapi");
    }

    @DeleteMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}")
    @Operation(operationId = "communityMessagesCommunitiesDisconnect", summary = "Disconnect a VK community inbox")
    @ApiResponse(
            responseCode = "200",
            description = "Disconnected",
            content = @Content(schema = @Schema(implementation = AuthDtos.MessageResponse.class)))
    public AuthDtos.MessageResponse disconnect(@PathVariable UUID workspaceId, @PathVariable UUID connectionId) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/community-messages/oauth/start")
    @Operation(operationId = "communityMessagesOauthStart", summary = "Start VK community OAuth for messages")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(
                            schema =
                                    @Schema(
                                            implementation =
                                                    CommunityMessagesDtos.CommunityMessagesOauthStartResponse.class)))
    public CommunityMessagesDtos.CommunityMessagesOauthStartResponse startOauth(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CommunityMessagesDtos.CommunityMessagesOauthStartRequest request) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/community-messages/oauth/callback")
    @Operation(operationId = "communityMessagesOauthCallback", summary = "Finish VK community OAuth for messages")
    @ApiResponse(
            responseCode = "200",
            description = "Connected",
            content =
                    @Content(schema = @Schema(implementation = CommunityMessagesDtos.CommunityMessageConnection.class)))
    public CommunityMessagesDtos.CommunityMessageConnection finishOauth(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CommunityMessagesDtos.CommunityMessagesOauthCallbackRequest request) {
        throw new NotImplementedException("openapi");
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations")
    @Operation(operationId = "communityMessagesConversationsList", summary = "List community conversations")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(schema = @Schema(implementation = CommunityMessagesDtos.CommunityConversationList.class)))
    public CommunityMessagesDtos.CommunityConversationList conversations(
            @PathVariable UUID workspaceId,
            @PathVariable UUID connectionId,
            @RequestParam(required = false, defaultValue = "all") String filter,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) Integer count) {
        throw new NotImplementedException("openapi");
    }

    @GetMapping(
            "/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/messages")
    @Operation(operationId = "communityMessagesHistory", summary = "Get community conversation history")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = CommunityMessagesDtos.CommunityChatHistory.class)))
    public CommunityMessagesDtos.CommunityChatHistory history(
            @PathVariable UUID workspaceId,
            @PathVariable UUID connectionId,
            @PathVariable long peerId,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) Integer count) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping(
            "/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/messages")
    @Operation(operationId = "communityMessagesSend", summary = "Send a reply in a community conversation")
    @ApiResponse(
            responseCode = "200",
            description = "Sent",
            content =
                    @Content(
                            schema =
                                    @Schema(implementation = CommunityMessagesDtos.SendCommunityMessageResponse.class)))
    public CommunityMessagesDtos.SendCommunityMessageResponse send(
            @PathVariable UUID workspaceId,
            @PathVariable UUID connectionId,
            @PathVariable long peerId,
            @Valid @RequestBody CommunityMessagesDtos.SendCommunityMessageRequest request) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping(
            "/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/read")
    @Operation(operationId = "communityMessagesMarkRead", summary = "Mark a community conversation as read")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = AuthDtos.MessageResponse.class)))
    public AuthDtos.MessageResponse markRead(
            @PathVariable UUID workspaceId, @PathVariable UUID connectionId, @PathVariable long peerId) {
        throw new NotImplementedException("openapi");
    }
}
