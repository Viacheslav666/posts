package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.tools.VkToolsService;
import ru.posts.api.web.dto.tools.VkToolsDtos;
import ru.posts.security.auth.SecurityAuthSupport;

@RestController
@Validated
@Profile("!openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "VK tools", description = "Useful VK admin tools with rate-limited background jobs")
@OpenApiResponses
public class VkToolsController {

    private final VkToolsService tools;

    public VkToolsController(VkToolsService tools) {
        this.tools = tools;
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/resolve")
    @Operation(operationId = "vkToolsResolve", summary = "Resolve a VK link, screen name or mention to a numeric id")
    public VkToolsDtos.ResolveResponse resolve(
            @PathVariable UUID workspaceId, @Valid @RequestBody VkToolsDtos.ResolveRequest request) {
        return tools.resolve(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, request);
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs")
    @Operation(operationId = "vkToolsJobsList", summary = "List VK tool jobs in a workspace")
    public VkToolsDtos.JobList listJobs(@PathVariable UUID workspaceId) {
        return tools.listJobs(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}")
    @Operation(operationId = "vkToolsJobGet", summary = "Get VK tool job progress")
    public VkToolsDtos.Job getJob(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        return tools.getJob(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, jobId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}/cancel")
    @Operation(operationId = "vkToolsJobCancel", summary = "Cancel a VK tool job")
    public VkToolsDtos.Job cancelJob(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        return tools.cancelJob(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, jobId);
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}/resume")
    @Operation(operationId = "vkToolsJobResume", summary = "Resume a paused VK tool job")
    public VkToolsDtos.Job resumeJob(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        return tools.resumeJob(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, jobId);
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/groups-export")
    @Operation(operationId = "vkToolsGroupsExport", summary = "Export connected and admin VK groups with ids and links")
    public VkToolsDtos.GroupExport exportGroups(@PathVariable UUID workspaceId) {
        return tools.exportGroups(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @GetMapping(
            value = "/api/v1/workspaces/{workspaceId}/tools/vk/groups-export/file",
            produces = {"text/csv", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"})
    @Operation(
            operationId = "vkToolsGroupsExportFile",
            summary = "Download the VK groups list as CSV or XLSX with subscriber counts")
    public ResponseEntity<byte[]> exportGroupsFile(
            @PathVariable UUID workspaceId, @RequestParam(defaultValue = "csv") String format) {
        VkToolsDtos.GroupExportFile export =
                tools.exportGroupsFile(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, format);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + export.filename() + "\"")
                .contentType(MediaType.parseMediaType(export.contentType()))
                .body(export.body());
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/wall/preview")
    @Operation(operationId = "vkToolsWallPreview", summary = "Preview wall posts matching delete filters")
    public VkToolsDtos.PreviewResponse previewWall(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        return tools.previewWall(SecurityAuthSupport.requirePrincipal().userId(), channelId, filters);
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/wall/delete")
    @Operation(operationId = "vkToolsWallDelete", summary = "Start a confirmed wall delete job")
    public VkToolsDtos.Job deleteWall(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        return tools.startWallDelete(SecurityAuthSupport.requirePrincipal().userId(), channelId, request);
    }

    @GetMapping("/api/v1/channels/{channelId}/tools/vk/photo-albums")
    @Operation(operationId = "vkToolsPhotoAlbums", summary = "List photo albums of a connected VK community")
    public VkToolsDtos.AlbumList photoAlbums(@PathVariable UUID channelId) {
        return tools.photoAlbums(SecurityAuthSupport.requirePrincipal().userId(), channelId);
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/photos/preview")
    @Operation(operationId = "vkToolsPhotosPreview", summary = "Preview photos matching delete filters")
    public VkToolsDtos.PreviewResponse previewPhotos(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        return tools.previewPhotos(SecurityAuthSupport.requirePrincipal().userId(), channelId, filters);
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/photos/delete")
    @Operation(operationId = "vkToolsPhotosDelete", summary = "Start a confirmed photo delete job")
    public VkToolsDtos.Job deletePhotos(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        return tools.startPhotosDelete(SecurityAuthSupport.requirePrincipal().userId(), channelId, request);
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/videos/preview")
    @Operation(operationId = "vkToolsVideosPreview", summary = "Preview videos matching delete filters")
    public VkToolsDtos.PreviewResponse previewVideos(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        return tools.previewVideos(SecurityAuthSupport.requirePrincipal().userId(), channelId, filters);
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/videos/delete")
    @Operation(operationId = "vkToolsVideosDelete", summary = "Start a confirmed video delete job")
    public VkToolsDtos.Job deleteVideos(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        return tools.startVideosDelete(SecurityAuthSupport.requirePrincipal().userId(), channelId, request);
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/members/preview")
    @Operation(operationId = "vkToolsMembersPreview", summary = "Preview deleted or banned community members")
    public VkToolsDtos.PreviewResponse previewMembers(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        return tools.previewMembers(SecurityAuthSupport.requirePrincipal().userId(), channelId, filters);
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/members/cleanup")
    @Operation(
            operationId = "vkToolsMembersCleanup",
            summary = "Start a confirmed cleanup of deleted or banned members")
    public VkToolsDtos.Job cleanupMembers(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        return tools.startMembersCleanup(SecurityAuthSupport.requirePrincipal().userId(), channelId, request);
    }

    @GetMapping("/api/v1/channels/{channelId}/tools/vk/audit")
    @Operation(operationId = "vkToolsCommunityAudit", summary = "Audit a connected VK community")
    public VkToolsDtos.AuditResponse audit(@PathVariable UUID channelId) {
        return tools.audit(SecurityAuthSupport.requirePrincipal().userId(), channelId);
    }
}
