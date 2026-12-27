package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
import ru.posts.api.web.dto.tools.VkToolsDtos;

@RestController
@Profile("openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "VK tools", description = "Useful VK admin tools with rate-limited background jobs")
@OpenApiResponses
public class VkToolsOpenApiController {

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/resolve")
    @Operation(operationId = "vkToolsResolve", summary = "Resolve a VK link, screen name or mention to a numeric id")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.ResolveResponse.class)))
    public VkToolsDtos.ResolveResponse resolve(
            @PathVariable UUID workspaceId, @Valid @RequestBody VkToolsDtos.ResolveRequest request) {
        throw new NotImplementedException("vkToolsResolve");
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs")
    @Operation(operationId = "vkToolsJobsList", summary = "List VK tool jobs in a workspace")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.JobList.class)))
    public VkToolsDtos.JobList listJobs(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("vkToolsJobsList");
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}")
    @Operation(operationId = "vkToolsJobGet", summary = "Get VK tool job progress")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.Job.class)))
    public VkToolsDtos.Job getJob(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        throw new NotImplementedException("vkToolsJobGet");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}/cancel")
    @Operation(operationId = "vkToolsJobCancel", summary = "Cancel a VK tool job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.Job.class)))
    public VkToolsDtos.Job cancelJob(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        throw new NotImplementedException("vkToolsJobCancel");
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}/resume")
    @Operation(operationId = "vkToolsJobResume", summary = "Resume a paused VK tool job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.Job.class)))
    public VkToolsDtos.Job resumeJob(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        throw new NotImplementedException("vkToolsJobResume");
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/tools/vk/groups-export")
    @Operation(operationId = "vkToolsGroupsExport", summary = "Export connected and admin VK groups with ids and links")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.GroupExport.class)))
    public VkToolsDtos.GroupExport exportGroups(@PathVariable UUID workspaceId) {
        throw new NotImplementedException("vkToolsGroupsExport");
    }

    @GetMapping(
            value = "/api/v1/workspaces/{workspaceId}/tools/vk/groups-export/file",
            produces = {"text/csv", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"})
    @Operation(
            operationId = "vkToolsGroupsExportFile",
            summary = "Download the VK groups list as CSV or XLSX with subscriber counts")
    @ApiResponse(responseCode = "200", description = "CSV or XLSX file")
    public byte[] exportGroupsFile(@PathVariable UUID workspaceId, @RequestParam(defaultValue = "csv") String format) {
        throw new NotImplementedException("vkToolsGroupsExportFile");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/wall/preview")
    @Operation(operationId = "vkToolsWallPreview", summary = "Preview wall posts matching delete filters")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.PreviewResponse.class)))
    public VkToolsDtos.PreviewResponse previewWall(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        throw new NotImplementedException("vkToolsWallPreview");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/wall/delete")
    @Operation(operationId = "vkToolsWallDelete", summary = "Start a confirmed wall delete job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.Job.class)))
    public VkToolsDtos.Job deleteWall(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        throw new NotImplementedException("vkToolsWallDelete");
    }

    @GetMapping("/api/v1/channels/{channelId}/tools/vk/photo-albums")
    @Operation(operationId = "vkToolsPhotoAlbums", summary = "List photo albums of a connected VK community")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.AlbumList.class)))
    public VkToolsDtos.AlbumList photoAlbums(@PathVariable UUID channelId) {
        throw new NotImplementedException("vkToolsPhotoAlbums");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/photos/preview")
    @Operation(operationId = "vkToolsPhotosPreview", summary = "Preview photos matching delete filters")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.PreviewResponse.class)))
    public VkToolsDtos.PreviewResponse previewPhotos(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        throw new NotImplementedException("vkToolsPhotosPreview");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/photos/delete")
    @Operation(operationId = "vkToolsPhotosDelete", summary = "Start a confirmed photo delete job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.Job.class)))
    public VkToolsDtos.Job deletePhotos(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        throw new NotImplementedException("vkToolsPhotosDelete");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/videos/preview")
    @Operation(operationId = "vkToolsVideosPreview", summary = "Preview videos matching delete filters")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.PreviewResponse.class)))
    public VkToolsDtos.PreviewResponse previewVideos(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        throw new NotImplementedException("vkToolsVideosPreview");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/videos/delete")
    @Operation(operationId = "vkToolsVideosDelete", summary = "Start a confirmed video delete job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.Job.class)))
    public VkToolsDtos.Job deleteVideos(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        throw new NotImplementedException("vkToolsVideosDelete");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/members/preview")
    @Operation(operationId = "vkToolsMembersPreview", summary = "Preview deleted or banned community members")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.PreviewResponse.class)))
    public VkToolsDtos.PreviewResponse previewMembers(
            @PathVariable UUID channelId, @Valid @RequestBody(required = false) VkToolsDtos.ScanFilters filters) {
        throw new NotImplementedException("vkToolsMembersPreview");
    }

    @PostMapping("/api/v1/channels/{channelId}/tools/vk/members/cleanup")
    @Operation(
            operationId = "vkToolsMembersCleanup",
            summary = "Start a confirmed cleanup of deleted or banned members")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.Job.class)))
    public VkToolsDtos.Job cleanupMembers(
            @PathVariable UUID channelId, @Valid @RequestBody VkToolsDtos.DeleteRequest request) {
        throw new NotImplementedException("vkToolsMembersCleanup");
    }

    @GetMapping("/api/v1/channels/{channelId}/tools/vk/audit")
    @Operation(operationId = "vkToolsCommunityAudit", summary = "Audit a connected VK community")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = VkToolsDtos.AuditResponse.class)))
    public VkToolsDtos.AuditResponse audit(@PathVariable UUID channelId) {
        throw new NotImplementedException("vkToolsCommunityAudit");
    }
}
