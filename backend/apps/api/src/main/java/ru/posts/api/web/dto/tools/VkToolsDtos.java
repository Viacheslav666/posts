package ru.posts.api.web.dto.tools;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ru.posts.api.tools.VkToolsLimits;

public final class VkToolsDtos {

    private VkToolsDtos() {}

    @Schema(name = "VkToolsResolveRequest")
    public record ResolveRequest(@NotBlank String query) {}

    @Schema(name = "VkToolsResolveResponse")
    public record ResolveResponse(
            String query,
            String type,
            long id,
            Long ownerId,
            String name,
            String screenName,
            String avatarUrl,
            String url,
            String originalUrl) {}

    @Schema(name = "VkToolsScanFilters")
    public record ScanFilters(
            Instant from,
            Instant to,
            Boolean onlyReposts,
            Boolean onlyWithLinks,
            String keyword,
            @Min(value = 1, message = "Лимит должен быть не меньше 1")
                    @Max(
                            value = VkToolsLimits.GLOBAL_ITEM_MAX,
                            message = "Максимум 1000 за один запуск. Защита от капчи и лимитов VK.")
                    @Schema(description = "Per-run item cap. Wall and photos: 1000, videos: 200, members: 500.")
                    Integer limit,
            String albumId,
            String source,
            @Size(
                            max = VkToolsLimits.WALL_LINKS_MAX,
                            message = "Максимум 1000 ссылок на посты за один запуск. Защита от капчи и лимитов VK.")
                    List<String> links,
            @Min(value = 0, message = "Отступ не может быть отрицательным") Integer offset,
            String authorFilter,
            List<String> attachmentTypes,
            Integer likesFrom,
            Integer likesTo,
            Integer commentsFrom,
            Integer commentsTo,
            Integer viewsFrom,
            Integer viewsTo,
            Integer repostsFrom,
            Integer repostsTo,
            Double likesViewsFrom,
            Double likesViewsTo,
            Double commentsViewsFrom,
            Double commentsViewsTo,
            Double repostsViewsFrom,
            Double repostsViewsTo,
            List<String> allowWords,
            List<String> denyWords,
            Boolean checkRepostText) {}

    @Schema(name = "VkToolsPreviewResponse")
    public record PreviewResponse(int matchedCount, int scannedCount, List<PreviewItem> sample) {}

    @Schema(name = "VkToolsPreviewItem")
    public record PreviewItem(String id, String title, Instant date) {}

    @Schema(name = "VkToolsDeleteRequest")
    public record DeleteRequest(@NotNull Boolean confirm, @NotNull Integer confirmCount, @Valid ScanFilters filters) {}

    @Schema(name = "VkToolsJob")
    public record Job(
            UUID id,
            UUID workspaceId,
            UUID channelId,
            String tool,
            String status,
            Map<String, Object> filters,
            int matchedCount,
            int processedCount,
            int deletedCount,
            int failedCount,
            boolean cancelRequested,
            String errorCode,
            String errorMessage,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt) {}

    @Schema(name = "VkToolsJobList")
    public record JobList(List<Job> items) {}

    @Schema(name = "VkToolsAlbum")
    public record Album(String id, String title, int size) {}

    @Schema(name = "VkToolsAlbumList")
    public record AlbumList(List<Album> items) {}

    @Schema(name = "VkToolsAuditResponse")
    public record AuditResponse(
            UUID channelId,
            String title,
            String screenName,
            long ownerId,
            Integer membersCount,
            Integer wallCount,
            Integer photoCount,
            Integer videoCount,
            boolean verified,
            String description,
            List<String> notes) {}

    @Schema(name = "VkToolsGroupExportItem")
    public record GroupExportItem(
            String id, String name, String screenName, String url, String source, Integer membersCount) {}

    @Schema(name = "VkToolsGroupExport")
    public record GroupExport(List<GroupExportItem> items) {}

    public record GroupExportFile(String filename, String contentType, byte[] body) {}
}
