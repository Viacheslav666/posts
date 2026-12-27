package ru.posts.api.web.dto.tools;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class WallAuditDtos {

    private WallAuditDtos() {}

    @Schema(name = "WallAuditStartRequest")
    public record StartRequest(
            String scope,
            List<UUID> channelIds,
            String triggerWords,
            Boolean searchAds,
            Integer dailyLimit,
            String postedFrom) {}

    @Schema(name = "WallAuditCurrentResponse")
    public record CurrentResponse(Job job) {}

    @Schema(name = "WallAuditJob")
    public record Job(
            UUID id,
            UUID workspaceId,
            String status,
            String scope,
            List<UUID> channelIds,
            List<String> triggerWords,
            boolean searchAds,
            int dailyLimit,
            int communitiesTotal,
            int communitiesChecked,
            int communitiesRemaining,
            int communitiesCheckedToday,
            int findingsCount,
            int pendingFindings,
            boolean cancelRequested,
            boolean pauseRequested,
            boolean deleteRequested,
            String errorCode,
            String errorMessage,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt,
            String postedFrom,
            int cursorChannelIndex,
            List<String> checkedChannelIds) {}

    @Schema(name = "WallAuditFinding")
    public record Finding(
            UUID id,
            UUID channelId,
            String communityTitle,
            String communityUrl,
            String postUrl,
            String postText,
            String triggerWord,
            boolean ad,
            String erid,
            Instant postedAt,
            String status) {}

    @Schema(name = "WallAuditFindingList")
    public record FindingList(List<Finding> items, long total, List<String> months) {}

    @Schema(name = "WallAuditFindingIdsRequest")
    public record FindingIdsRequest(List<UUID> ids, Boolean confirm, Boolean skipAds, Boolean allActive) {}

    @Schema(name = "WallAuditActionResponse")
    public record ActionResponse(int updated, Job job) {}
}
