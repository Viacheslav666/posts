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
            String postedFrom,
            String postedTo,
            List<UUID> scanChannelIds) {

        public StartRequest(
                String scope,
                List<UUID> channelIds,
                String triggerWords,
                Boolean searchAds,
                Integer dailyLimit,
                String postedFrom) {
            this(scope, channelIds, triggerWords, searchAds, dailyLimit, postedFrom, null, null);
        }
    }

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
            List<String> checkedChannelIds,
            String postedTo,
            List<String> excludedChannelIds,
            List<String> runChannelIds) {}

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
            String status,
            Integer deleteErrorCode,
            String deleteErrorMessage) {}

    @Schema(name = "WallAuditFindingList")
    public record FindingList(List<Finding> items, long total, List<String> months) {}

    @Schema(name = "WallAuditFindingIdsRequest")
    public record FindingIdsRequest(List<UUID> ids, Boolean confirm, Boolean skipAds, Boolean allActive) {}

    @Schema(name = "WallAuditActionResponse")
    public record ActionResponse(int updated, Job job) {}

    @Schema(name = "WallAuditConfirmRequest")
    public record ConfirmRequest(Boolean confirm) {}

    @Schema(name = "WallAuditChannelIdsRequest")
    public record ChannelIdsRequest(List<UUID> channelIds) {}

    @Schema(name = "WallAuditGroup")
    public record Group(
            UUID channelId,
            String title,
            String url,
            String username,
            String externalId,
            String checkedUntil,
            boolean wallComplete,
            String status) {}

    @Schema(name = "WallAuditGroupCandidate")
    public record GroupCandidate(UUID channelId, String title, String url) {}

    @Schema(name = "WallAuditGroupList")
    public record GroupList(
            List<Group> items, long total, List<UUID> uncheckedChannelIds, List<GroupCandidate> available) {}
}
