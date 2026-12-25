package ru.posts.api.account;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.admin.ServiceAdminService;
import ru.posts.api.billing.BillingService;
import ru.posts.api.billing.WalletLedgerService;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.account.AccountDtos;
import ru.posts.api.web.dto.billing.BillingDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.LedgerEntryEntity;
import ru.posts.persistence.entity.PlanEntity;
import ru.posts.persistence.entity.ReferralEntity;
import ru.posts.persistence.entity.UserActivityLogEntity;
import ru.posts.persistence.entity.UserEntity;
import ru.posts.persistence.entity.UserIdentityEntity;
import ru.posts.persistence.entity.WorkspaceEntity;
import ru.posts.persistence.repository.AuditLogRepository;
import ru.posts.persistence.repository.LedgerEntryRepository;
import ru.posts.persistence.repository.PlanRepository;
import ru.posts.persistence.repository.ReferralRepository;
import ru.posts.persistence.repository.SessionRepository;
import ru.posts.persistence.repository.UserActivityLogRepository;
import ru.posts.persistence.repository.UserIdentityRepository;
import ru.posts.persistence.repository.UserRepository;
import ru.posts.persistence.repository.WorkspaceRepository;

@Service
@Profile("!openapi")
public class AccountServiceImpl implements AccountService {

    private final UserRepository userRepository;
    private final UserIdentityRepository userIdentityRepository;
    private final WorkspaceRepository workspaceRepository;
    private final PlanRepository planRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final ReferralRepository referralRepository;
    private final UserActivityLogRepository activityLogRepository;
    private final SessionRepository sessionRepository;
    private final AuditLogRepository auditLogRepository;
    private final WalletLedgerService walletLedgerService;
    private final WorkspaceAccessService access;
    private final BillingService billingService;
    private final ServiceAdminService serviceAdminService;
    private final UserActivityRecorder activityRecorder;
    private final String appBaseUrl;

    public AccountServiceImpl(
            UserRepository userRepository,
            UserIdentityRepository userIdentityRepository,
            WorkspaceRepository workspaceRepository,
            PlanRepository planRepository,
            LedgerEntryRepository ledgerEntryRepository,
            ReferralRepository referralRepository,
            UserActivityLogRepository activityLogRepository,
            SessionRepository sessionRepository,
            AuditLogRepository auditLogRepository,
            WalletLedgerService walletLedgerService,
            WorkspaceAccessService access,
            BillingService billingService,
            ServiceAdminService serviceAdminService,
            UserActivityRecorder activityRecorder,
            @Value("${posts.auth.app-base-url:http://localhost:3000}") String appBaseUrl) {
        this.userRepository = userRepository;
        this.userIdentityRepository = userIdentityRepository;
        this.workspaceRepository = workspaceRepository;
        this.planRepository = planRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.referralRepository = referralRepository;
        this.activityLogRepository = activityLogRepository;
        this.sessionRepository = sessionRepository;
        this.auditLogRepository = auditLogRepository;
        this.walletLedgerService = walletLedgerService;
        this.access = access;
        this.billingService = billingService;
        this.serviceAdminService = serviceAdminService;
        this.activityRecorder = activityRecorder;
        this.appBaseUrl = appBaseUrl;
    }

    @Override
    @Transactional
    public AccountDtos.Overview overview(UUID userId, UUID workspaceId) {
        UserEntity user = requireUser(userId);
        ensureReferral(user);
        activityRecorder.touch(user);
        access.requirePermission(workspaceId, userId, "workspace.view");
        List<UserIdentityEntity> identities = userIdentityRepository.findByUserIdOrderByCreatedAtAsc(userId);
        String vkId = identities.stream()
                .filter(identity -> "vk".equals(identity.getProvider()))
                .map(UserIdentityEntity::getProviderUserId)
                .findFirst()
                .orElse(null);
        List<AccountDtos.Identity> identityDtos = identities.stream()
                .map(identity -> new AccountDtos.Identity(
                        identity.getProvider(), identity.getProviderUserId(), identity.getCreatedAt()))
                .toList();
        return new AccountDtos.Overview(
                user.getId(),
                user.getCabinetId(),
                vkId,
                user.getEmail(),
                user.getName(),
                serviceAdminService.isServiceAdmin(user),
                identityDtos,
                subscriptionOf(user, workspaceId),
                user.getReferralCode(),
                referralUrl(user.getReferralCode()));
    }

    @Override
    @Transactional
    public AccountDtos.Partnership partnership(UUID userId) {
        UserEntity user = requireUser(userId);
        ensureReferral(user);
        List<ReferralEntity> rows = referralRepository.findByReferrerUserIdOrderByCreatedAtDesc(userId);
        List<AccountDtos.InvitedUser> invited = new ArrayList<>();
        long earned = 0L;
        for (ReferralEntity row : rows) {
            UserEntity referred = row.getReferredUserId() == null
                    ? null
                    : userRepository.findById(row.getReferredUserId()).orElse(null);
            invited.add(new AccountDtos.InvitedUser(
                    row.getReferredUserId(),
                    referred == null ? null : referred.getCabinetId(),
                    referred == null ? null : referred.getName(),
                    row.getCreatedAt()));
        }
        for (WorkspaceEntity workspace : workspaceRepository.findByOwnerUserIdAndDeletedAtIsNull(userId)) {
            for (LedgerEntryEntity entry :
                    ledgerEntryRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspace.getId())) {
                if ("referral".equals(entry.getKind()) && entry.getAmountKopecks() > 0) {
                    earned += entry.getAmountKopecks();
                }
            }
        }
        return new AccountDtos.Partnership(
                user.getReferralCode(), referralUrl(user.getReferralCode()), invited.size(), earned, invited);
    }

    @Override
    @Transactional(readOnly = true)
    public AccountDtos.ActivityPage activity(UUID userId, UUID workspaceId, String cursor, Integer limit) {
        int pageSize = limit == null ? 30 : Math.min(100, Math.max(1, limit));
        List<AccountDtos.ActivityEntry> items = new ArrayList<>();
        for (UserActivityLogEntity entry : activityLogRepository.findByUserIdOrderByCreatedAtDesc(userId)) {
            items.add(new AccountDtos.ActivityEntry(
                    entry.getId(),
                    entry.getCreatedAt(),
                    entry.getAction(),
                    entry.getDetail(),
                    entry.getIp(),
                    entry.getUserAgent(),
                    entry.getWorkspaceId()));
        }
        sessionRepository
                .findByUserIdOrderByLastUsedAtDesc(userId)
                .forEach(session -> items.add(new AccountDtos.ActivityEntry(
                        session.getId(),
                        session.getLastUsedAt() == null ? session.getCreatedAt() : session.getLastUsedAt(),
                        "session",
                        session.getUserAgent(),
                        session.getIp(),
                        session.getUserAgent(),
                        null)));
        if (workspaceId != null) {
            try {
                access.requirePermission(workspaceId, userId, "workspace.view");
                auditLogRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                        .filter(entry -> userId.equals(entry.getActorId()))
                        .forEach(entry -> items.add(new AccountDtos.ActivityEntry(
                                entry.getId(),
                                entry.getCreatedAt(),
                                entry.getAction(),
                                entry.getEntity(),
                                entry.getIp(),
                                null,
                                entry.getWorkspaceId())));
            } catch (ApiException ignored) {
                // Activity still returns personal events when workspace audit is unavailable.
            }
        }
        items.sort((a, b) -> b.createdAt().compareTo(a.createdAt()));
        int from = 0;
        if (cursor != null && !cursor.isBlank()) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).id().toString().equals(cursor)) {
                    from = i + 1;
                    break;
                }
            }
        }
        int to = Math.min(items.size(), from + pageSize);
        List<AccountDtos.ActivityEntry> page = items.subList(from, to);
        boolean hasMore = to < items.size();
        String next =
                hasMore && !page.isEmpty() ? page.get(page.size() - 1).id().toString() : null;
        return new AccountDtos.ActivityPage(page, next, hasMore);
    }

    @Override
    @Transactional
    public AccountDtos.Subscription setPaidAccess(UUID userId, AccountDtos.PaidAccessRequest request) {
        access.requirePermission(request.workspaceId(), userId, "billing.manage");
        WorkspaceEntity workspace = access.requireWorkspace(request.workspaceId());
        workspace.setPaidAccessEnabled(request.enabled());
        if (!request.enabled()) {
            workspace.setBillingStatus("frozen");
        } else if ("frozen".equals(workspace.getBillingStatus())) {
            workspace.setBillingStatus("active");
        }
        workspace.setUpdatedAt(Instant.now());
        workspaceRepository.save(workspace);
        activityRecorder.record(
                userId, workspace.getId(), request.enabled() ? "paid_access_on" : "paid_access_off", null, null, null);
        return subscriptionOf(requireUser(userId), workspace.getId());
    }

    @Override
    @Transactional
    public void ensureReferralCode(UUID userId) {
        userRepository.findById(userId).ifPresent(this::ensureReferral);
    }

    @Override
    @Transactional
    public void attachReferral(UUID referredUserId, String referralCode) {
        if (referredUserId == null || referralCode == null || referralCode.isBlank()) {
            return;
        }
        if (referralRepository.findByReferredUserId(referredUserId).isPresent()) {
            return;
        }
        userRepository
                .findByReferralCodeIgnoreCase(referralCode.trim())
                .filter(referrer -> !referrer.getId().equals(referredUserId))
                .ifPresent(referrer -> {
                    ReferralEntity row = new ReferralEntity();
                    row.setReferrerUserId(referrer.getId());
                    row.setReferredUserId(referredUserId);
                    row.setCode(referrer.getReferralCode());
                    row.setCreatedAt(Instant.now());
                    referralRepository.save(row);
                });
    }

    AccountDtos.Subscription subscriptionOf(UserEntity user, UUID workspaceId) {
        WorkspaceEntity workspace = workspaceRepository
                .findByIdAndDeletedAtIsNull(workspaceId)
                .orElseThrow(
                        () -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Workspace not found"));
        boolean admin =
                serviceAdminService.isServiceAdmin(user) || serviceAdminService.workspaceHasUnlimitedAccess(workspace);
        if (admin && ("frozen".equals(workspace.getBillingStatus()) || !workspace.isPaidAccessEnabled())) {
            workspace.setPaidAccessEnabled(true);
            workspace.setBillingStatus("active");
            workspace.setUpdatedAt(Instant.now());
            workspaceRepository.save(workspace);
        }
        BillingDtos.Wallet wallet;
        try {
            wallet = billingService.getWallet(user.getId(), workspaceId);
        } catch (ApiException ex) {
            var snapshot = walletLedgerService.getOrCreate(workspaceId);
            wallet = new BillingDtos.Wallet(
                    workspaceId,
                    snapshot.balanceKopecks(),
                    snapshot.bonusBalanceKopecks(),
                    snapshot.refundableKopecks(),
                    null,
                    0L,
                    "free",
                    ru.posts.api.web.dto.common.ApiEnums.BillingStatus.active);
        }
        PlanEntity plan = workspace.getPlanId() == null
                ? null
                : planRepository.findById(workspace.getPlanId()).orElse(null);
        LedgerEntryEntity lastCharge = ledgerEntryRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .filter(entry -> "charge".equals(entry.getKind()))
                .findFirst()
                .orElse(null);
        String billingStatus = workspace.isPaidAccessEnabled() ? workspace.getBillingStatus() : "frozen";
        var formatted = SubscriptionStatusFormatter.resolve(
                admin, billingStatus, wallet.balanceKopecks(), wallet.priceDayKopecks(), wallet.daysRemaining(), null);
        return new AccountDtos.Subscription(
                formatted.kind(),
                formatted.label(),
                formatted.paidUntil(),
                formatted.daysRemaining(),
                formatted.unlimited(),
                wallet.planCode(),
                plan == null ? wallet.planCode() : plan.getName(),
                wallet.priceDayKopecks(),
                wallet.balanceKopecks(),
                lastCharge == null ? null : Math.abs(lastCharge.getAmountKopecks()),
                lastCharge == null ? null : lastCharge.getCreatedAt(),
                workspace.isPaidAccessEnabled(),
                billingStatus);
    }

    private void ensureReferral(UserEntity user) {
        if (user.getReferralCode() != null && !user.getReferralCode().isBlank()) {
            return;
        }
        String code = user.getCabinetId() == null
                ? "LK"
                        + user.getId()
                                .toString()
                                .replace("-", "")
                                .substring(0, 10)
                                .toUpperCase(Locale.ROOT)
                : "LK" + user.getCabinetId();
        user.setReferralCode(code);
        userRepository.save(user);
    }

    private String referralUrl(String code) {
        String base = appBaseUrl.endsWith("/") ? appBaseUrl.substring(0, appBaseUrl.length() - 1) : appBaseUrl;
        return base + "/register?ref=" + code;
    }

    private UserEntity requireUser(UUID userId) {
        return userRepository
                .findById(userId)
                .filter(user -> user.getDeletedAt() == null)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "User not found"));
    }
}
