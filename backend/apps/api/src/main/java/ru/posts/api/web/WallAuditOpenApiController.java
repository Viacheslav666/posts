package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.error.NotImplementedException;
import ru.posts.api.web.dto.tools.WallAuditDtos;

@RestController
@Profile("openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "VK tools", description = "Useful VK admin tools with rate-limited background jobs")
@OpenApiResponses
public class WallAuditOpenApiController {

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit")
    @Operation(operationId = "wallAuditCurrent", summary = "Get the current community wall audit job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.CurrentResponse.class)))
    public WallAuditDtos.CurrentResponse current(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("wallAuditCurrent");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/start")
    @Operation(operationId = "wallAuditStart", summary = "Start a community wall audit job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.Job.class)))
    public WallAuditDtos.Job start(
            @PathVariable UUID workspaceId, @RequestBody(required = false) WallAuditDtos.StartRequest request) {
        throw new NotImplementedException("wallAuditStart");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/settings")
    @Operation(operationId = "wallAuditSettings", summary = "Save wall audit settings and prune stale findings")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.Job.class)))
    public WallAuditDtos.Job settings(
            @PathVariable UUID workspaceId, @RequestBody(required = false) WallAuditDtos.StartRequest request) {
        throw new NotImplementedException("wallAuditSettings");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/pause")
    @Operation(operationId = "wallAuditPause", summary = "Pause the community wall audit job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.Job.class)))
    public WallAuditDtos.Job pause(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("wallAuditPause");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/resume")
    @Operation(operationId = "wallAuditResume", summary = "Resume a paused community wall audit job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.Job.class)))
    public WallAuditDtos.Job resume(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("wallAuditResume");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/stop")
    @Operation(operationId = "wallAuditStop", summary = "Pause the community wall audit job without losing progress")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.Job.class)))
    public WallAuditDtos.Job stop(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("wallAuditStop");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/reset")
    @Operation(operationId = "wallAuditReset", summary = "Start a new wall audit round from the first community")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.Job.class)))
    public WallAuditDtos.Job reset(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("wallAuditReset");
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings")
    @Operation(operationId = "wallAuditFindings", summary = "List wall posts waiting for review")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.FindingList.class)))
    public WallAuditDtos.FindingList findings(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset) {
        throw new NotImplementedException("wallAuditFindings");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/hide")
    @Operation(
            operationId = "wallAuditFindingsHide",
            summary = "Keep selected posts and hide them from the review list")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.ActionResponse.class)))
    public WallAuditDtos.ActionResponse hide(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.FindingIdsRequest request) {
        throw new NotImplementedException("wallAuditFindingsHide");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/delete")
    @Operation(operationId = "wallAuditFindingsDelete", summary = "Queue VK deletion of selected review posts")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.ActionResponse.class)))
    public WallAuditDtos.ActionResponse delete(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.FindingIdsRequest request) {
        throw new NotImplementedException("wallAuditFindingsDelete");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/clear")
    @Operation(
            operationId = "wallAuditFindingsClear",
            summary = "Remove non-ad review posts from the table without deleting them in VK")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WallAuditDtos.ActionResponse.class)))
    public WallAuditDtos.ActionResponse clear(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("wallAuditFindingsClear");
    }
}
