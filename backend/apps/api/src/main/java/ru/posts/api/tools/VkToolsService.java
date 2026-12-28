package ru.posts.api.tools;

import java.util.UUID;
import ru.posts.api.web.dto.tools.VkToolsDtos;

public interface VkToolsService {

    VkToolsDtos.ResolveResponse resolve(UUID userId, UUID workspaceId, VkToolsDtos.ResolveRequest request);

    VkToolsDtos.PreviewResponse previewWall(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters);

    VkToolsDtos.Job startWallDelete(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request);

    VkToolsDtos.AlbumList photoAlbums(UUID userId, UUID channelId);

    VkToolsDtos.PreviewResponse previewPhotos(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters);

    VkToolsDtos.Job startPhotosDelete(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request);

    VkToolsDtos.PreviewResponse previewVideos(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters);

    VkToolsDtos.Job startVideosDelete(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request);

    VkToolsDtos.PreviewResponse previewMembers(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters);

    VkToolsDtos.Job startMembersCleanup(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request);

    VkToolsDtos.AuditResponse audit(UUID userId, UUID channelId);

    VkToolsDtos.GroupExport exportGroups(UUID userId, UUID workspaceId);

    VkToolsDtos.GroupExportFile exportGroupsFile(UUID userId, UUID workspaceId, String format);

    VkToolsDtos.JobList listJobs(UUID userId, UUID workspaceId);

    VkToolsDtos.Job getJob(UUID userId, UUID workspaceId, UUID jobId);

    VkToolsDtos.Job cancelJob(UUID userId, UUID workspaceId, UUID jobId);

    VkToolsDtos.Job resumeJob(UUID userId, UUID workspaceId, UUID jobId);
}
