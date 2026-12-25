package ru.posts.api.web.dto.account;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AccountDtos {

    private AccountDtos() {}

    @Schema(name = "AccountIdentity")
    public record Identity(String provider, String providerUserId, Instant linkedAt) {}

    @Schema(name = "AccountSubscription")
    public record Subscription(
            String kind,
            String label,
            LocalDate paidUntil,
            Integer daysRemaining,
            boolean unlimited,
            String planCode,
            String planName,
            long priceDayKopecks,
            long balanceKopecks,
            Long lastChargeKopecks,
            Instant lastChargeAt,
            boolean paidAccessEnabled,
            String billingStatus) {}

    @Schema(name = "AccountOverview")
    public record Overview(
            UUID userId,
            Long cabinetId,
            String vkId,
            String email,
            String name,
            boolean serviceAdmin,
            List<Identity> identities,
            Subscription subscription,
            String referralCode,
            String referralUrl) {}

    @Schema(name = "AccountPartnership")
    public record Partnership(
            String referralCode, String referralUrl, int invitedCount, long earnedKopecks, List<InvitedUser> invited) {}

    @Schema(name = "AccountInvitedUser")
    public record InvitedUser(UUID userId, Long cabinetId, String name, Instant createdAt) {}

    @Schema(name = "AccountActivityEntry")
    public record ActivityEntry(
            UUID id, Instant createdAt, String action, String detail, String ip, String userAgent, UUID workspaceId) {}

    @Schema(name = "AccountActivityPage")
    public record ActivityPage(List<ActivityEntry> items, String nextCursor, boolean hasMore) {}

    @Schema(name = "PaidAccessRequest")
    public record PaidAccessRequest(@NotNull UUID workspaceId, boolean enabled) {}

    @Schema(name = "AdminMemberRow")
    public record MemberRow(
            UUID userId,
            Long cabinetId,
            String vkId,
            String name,
            String email,
            Instant registeredAt,
            String planCode,
            String status,
            long balanceKopecks,
            long spentKopecks,
            int channelCount,
            Instant lastActivityAt,
            boolean serviceAdmin) {}

    @Schema(name = "AdminMembersKpi")
    public record MembersKpi(long totalUsers, long activeUsers, long paidUsers, long revenueKopecks) {}

    @Schema(name = "AdminMembersPage")
    public record MembersPage(MembersKpi kpi, List<MemberRow> items, int total) {}
}
