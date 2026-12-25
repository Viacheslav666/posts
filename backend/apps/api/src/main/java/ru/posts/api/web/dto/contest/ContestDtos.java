package ru.posts.api.web.dto.contest;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ContestDtos {

    private ContestDtos() {}

    @Schema(name = "ContestCatalog")
    public record ContestCatalog(
            String subtitle,
            List<Map<String, Object>> current,
            List<Map<String, Object>> mechanics,
            List<Map<String, Object>> themes) {}

    @Schema(name = "Contest")
    public record Contest(
            UUID id,
            UUID workspaceId,
            UUID channelId,
            String contestType,
            String themePreset,
            String title,
            String postId,
            boolean enabled,
            Map<String, Object> config,
            List<Map<String, Object>> prizes,
            int maxAttemptsPerUser,
            boolean requireSubscription,
            boolean requireRepost,
            Instant startsAt,
            Instant endsAt,
            Instant createdAt,
            Instant updatedAt,
            ContestStats stats,
            List<ContestWinner> winners) {}

    @Schema(name = "ContestStats")
    public record ContestStats(long participants, long attempts, int prizesLeft) {}

    @Schema(name = "ContestWinner")
    public record ContestWinner(String vkUserId, String prizeWon, Instant wonAt) {}

    @Schema(name = "ContestCreate")
    public record ContestCreate(
            @NotNull UUID workspaceId,
            @NotNull UUID channelId,
            @NotBlank String contestType,
            String themePreset,
            @NotBlank @Size(max = 200) String title,
            String postId,
            Boolean enabled,
            Map<String, Object> config,
            List<Map<String, Object>> prizes,
            @Min(1) @Max(100) Integer maxAttemptsPerUser,
            Boolean requireSubscription,
            Boolean requireRepost,
            Instant startsAt,
            Instant endsAt) {}

    @Schema(name = "ContestPatch")
    public record ContestPatch(
            String title,
            String postId,
            Boolean enabled,
            Map<String, Object> config,
            List<Map<String, Object>> prizes,
            @Min(1) @Max(100) Integer maxAttemptsPerUser,
            Boolean requireSubscription,
            Boolean requireRepost,
            Instant startsAt,
            Instant endsAt,
            String themePreset) {}

    @Schema(name = "ContestList")
    public record ContestList(List<Contest> items) {}

    @Schema(name = "ContestAttempt")
    public record ContestAttempt(
            UUID id,
            UUID contestId,
            String vkUserId,
            String commentId,
            String moveText,
            String resultStatus,
            String prizeWon,
            String replyText,
            Instant createdAt) {}

    @Schema(name = "ContestAttemptList")
    public record ContestAttemptList(List<ContestAttempt> items) {}

    @Schema(name = "ContestPickWinnerRequest")
    public record ContestPickWinnerRequest(
            @NotNull UUID workspaceId,
            UUID channelId,
            @NotBlank String postUrl,
            Boolean requireLike,
            Boolean requireRepost,
            Boolean requireComment,
            Boolean requireMember,
            @Min(1) @Max(100) Integer winnerCount) {}

    @Schema(name = "ContestPickWinnerResponse")
    public record ContestPickWinnerResponse(
            String postUrl,
            long ownerId,
            long postId,
            List<Long> winners,
            int eligibleCount,
            ContestPickProtocol protocol) {}

    @Schema(name = "ContestPickProtocol")
    public record ContestPickProtocol(
            String seed, String seedMaterial, List<Long> eligible, Map<String, Object> filters, Instant pickedAt) {}
}
