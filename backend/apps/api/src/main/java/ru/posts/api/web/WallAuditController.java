package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.tools.WallAuditService;
import ru.posts.api.web.dto.tools.WallAuditDtos;
import ru.posts.security.auth.SecurityAuthSupport;

@RestController
@Validated
@Profile("!openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "VK tools", description = "Useful VK admin tools with rate-limited background jobs")
@OpenApiResponses
public class WallAuditController {

    private final WallAuditService audit;

    public WallAuditController(WallAuditService audit) {
        this.audit = audit;
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit")
    @Operation(operationId = "wallAuditCurrent", summary = "Get the current community wall audit job")
    public WallAuditDtos.CurrentResponse current(@PathVariable UUID workspaceId) {
        return audit.current(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/start")
    @Operation(operationId = "wallAuditStart", summary = "Start a community wall audit job")
    public WallAuditDtos.Job start(
            @PathVariable UUID workspaceId, @RequestBody(required = false) WallAuditDtos.StartRequest request) {
        return audit.start(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/settings")
    @Operation(operationId = "wallAuditSettings", summary = "Save wall audit settings and prune stale findings")
    public WallAuditDtos.Job settings(
            @PathVariable UUID workspaceId, @RequestBody(required = false) WallAuditDtos.StartRequest request) {
        return audit.saveSettings(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/pause")
    @Operation(operationId = "wallAuditPause", summary = "Pause the community wall audit job")
    public WallAuditDtos.Job pause(@PathVariable UUID workspaceId) {
        return audit.pause(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/resume")
    @Operation(operationId = "wallAuditResume", summary = "Resume a paused community wall audit job")
    public WallAuditDtos.Job resume(@PathVariable UUID workspaceId) {
        return audit.resume(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/stop")
    @Operation(operationId = "wallAuditStop", summary = "Pause the community wall audit job without losing progress")
    public WallAuditDtos.Job stop(@PathVariable UUID workspaceId) {
        return audit.stop(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/reset")
    @Operation(operationId = "wallAuditReset", summary = "Start a new wall audit round from the first community")
    public WallAuditDtos.Job reset(@PathVariable UUID workspaceId) {
        return audit.reset(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups")
    @Operation(operationId = "wallAuditGroups", summary = "List communities in the wall audit robot scan list")
    public WallAuditDtos.GroupList groups(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset) {
        return audit.groups(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, q, status, limit, offset);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups/exclude")
    @Operation(
            operationId = "wallAuditGroupsExclude",
            summary = "Remove selected communities from the robot scan list without disconnecting VK")
    public WallAuditDtos.GroupList excludeGroups(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.ChannelIdsRequest request) {
        return audit.excludeGroups(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups/include")
    @Operation(operationId = "wallAuditGroupsInclude", summary = "Add communities back to the robot scan list")
    public WallAuditDtos.GroupList includeGroups(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.ChannelIdsRequest request) {
        return audit.includeGroups(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups/reset-progress")
    @Operation(
            operationId = "wallAuditGroupsResetProgress",
            summary = "Reset community scan progress so groups can be checked again")
    public WallAuditDtos.ActionResponse resetGroupProgress(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.ConfirmRequest request) {
        return audit.resetGroupProgress(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings")
    @Operation(operationId = "wallAuditFindings", summary = "List wall posts waiting for review")
    public WallAuditDtos.FindingList findings(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) @Min(1) @Max(1000) Integer limit,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) String status) {
        return audit.findings(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId, month, sort, limit, offset, status);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/clear-results")
    @Operation(
            operationId = "wallAuditFindingsClearResults",
            summary = "Clear review findings without deleting VK posts and reset group scan progress")
    public WallAuditDtos.ActionResponse clearFindings(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.ConfirmRequest request) {
        return audit.clearResults(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/hide")
    @Operation(
            operationId = "wallAuditFindingsHide",
            summary = "Keep selected posts and hide them from the review list")
    public WallAuditDtos.ActionResponse hide(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.FindingIdsRequest request) {
        return audit.hide(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/delete")
    @Operation(operationId = "wallAuditFindingsDelete", summary = "Queue VK deletion of selected review posts")
    public WallAuditDtos.ActionResponse delete(
            @PathVariable UUID workspaceId, @RequestBody WallAuditDtos.FindingIdsRequest request) {
        return audit.queueDelete(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/stop-deletions")
    @Operation(
            operationId = "wallAuditFindingsStopDeletions",
            summary = "Cancel queued VK deletions and return those posts to review")
    public WallAuditDtos.ActionResponse stopDeletions(@PathVariable UUID workspaceId) {
        return audit.stopDeletions(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/clear")
    @Operation(
            operationId = "wallAuditFindingsClear",
            summary = "Remove non-ad review posts from the table without deleting them in VK")
    public WallAuditDtos.ActionResponse clear(@PathVariable UUID workspaceId) {
        return audit.clearTable(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/hide-deleted")
    @Operation(
            operationId = "wallAuditFindingsHideDeleted",
            summary = "Hide review rows whose VK posts were already deleted")
    public WallAuditDtos.ActionResponse hideDeleted(@PathVariable UUID workspaceId) {
        return audit.hideDeleted(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }
}
