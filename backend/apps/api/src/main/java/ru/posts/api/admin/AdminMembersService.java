package ru.posts.api.admin;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.web.dto.account.AccountDtos;
import ru.posts.persistence.entity.PaymentEntity;
import ru.posts.persistence.entity.PlanEntity;
import ru.posts.persistence.entity.UserEntity;
import ru.posts.persistence.entity.UserIdentityEntity;
import ru.posts.persistence.entity.WorkspaceEntity;
import ru.posts.persistence.jdbc.WalletLedgerJdbc;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.LedgerEntryRepository;
import ru.posts.persistence.repository.PaymentRepository;
import ru.posts.persistence.repository.PlanRepository;
import ru.posts.persistence.repository.UserIdentityRepository;
import ru.posts.persistence.repository.UserRepository;
import ru.posts.persistence.repository.WorkspaceRepository;

@Service
@Profile("!openapi")
public class AdminMembersService {

    private final PlatformAdminGuard platformAdminGuard;
    private final ServiceAdminService serviceAdminService;
    private final UserRepository userRepository;
    private final UserIdentityRepository userIdentityRepository;
    private final WorkspaceRepository workspaceRepository;
    private final PlanRepository planRepository;
    private final ChannelRepository channelRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final PaymentRepository paymentRepository;
    private final WalletLedgerJdbc walletLedgerJdbc;

    public AdminMembersService(
            PlatformAdminGuard platformAdminGuard,
            ServiceAdminService serviceAdminService,
            UserRepository userRepository,
            UserIdentityRepository userIdentityRepository,
            WorkspaceRepository workspaceRepository,
            PlanRepository planRepository,
            ChannelRepository channelRepository,
            LedgerEntryRepository ledgerEntryRepository,
            PaymentRepository paymentRepository,
            WalletLedgerJdbc walletLedgerJdbc) {
        this.platformAdminGuard = platformAdminGuard;
        this.serviceAdminService = serviceAdminService;
        this.userRepository = userRepository;
        this.userIdentityRepository = userIdentityRepository;
        this.workspaceRepository = workspaceRepository;
        this.planRepository = planRepository;
        this.channelRepository = channelRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.paymentRepository = paymentRepository;
        this.walletLedgerJdbc = walletLedgerJdbc;
    }

    @Transactional(readOnly = true)
    public AccountDtos.MembersPage listMembers(UUID actorId, String q, String sort, String order) {
        platformAdminGuard.requirePlatformAdmin(actorId);
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<AccountDtos.MemberRow> rows = new ArrayList<>();
        long active = 0;
        long paid = 0;
        long revenue = 0;
        Instant activeSince = Instant.now().minus(30, ChronoUnit.DAYS);
        List<UserEntity> users = userRepository.findByDeletedAtIsNullOrderByCreatedAtDesc();
        for (UserEntity user : users) {
            AccountDtos.MemberRow row = toRow(user);
            revenue += succeededPayments(user.getId());
            if (row.lastActivityAt() != null && row.lastActivityAt().isAfter(activeSince)) {
                active++;
            }
            if ("paid".equals(row.status()) || "admin".equals(row.status())) {
                paid++;
            }
            if (query.isEmpty() || matches(row, query)) {
                rows.add(row);
            }
        }
        sortRows(rows, sort, order);
        return new AccountDtos.MembersPage(
                new AccountDtos.MembersKpi(users.size(), active, paid, revenue), rows, rows.size());
    }

    private AccountDtos.MemberRow toRow(UserEntity user) {
        List<WorkspaceEntity> owned = workspaceRepository.findByOwnerUserIdAndDeletedAtIsNull(user.getId());
        WorkspaceEntity primary = owned.isEmpty() ? null : owned.get(0);
        PlanEntity plan = primary == null || primary.getPlanId() == null
                ? null
                : planRepository.findById(primary.getPlanId()).orElse(null);
        long balance = 0;
        long spent = 0;
        int channels = 0;
        for (WorkspaceEntity workspace : owned) {
            var wallet = walletLedgerJdbc.find(workspace.getId()).orElse(null);
            if (wallet != null) {
                balance += wallet.balanceKopecks();
            }
            spent += ledgerEntryRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspace.getId()).stream()
                    .filter(entry -> entry.getAmountKopecks() < 0)
                    .mapToLong(entry -> Math.abs(entry.getAmountKopecks()))
                    .sum();
            channels += (int) channelRepository.countActiveByWorkspaceId(workspace.getId());
        }
        boolean admin = serviceAdminService.isServiceAdmin(user);
        String status;
        if (admin) {
            status = "admin";
        } else if (primary != null && "trial".equals(primary.getBillingStatus())) {
            status = "trial";
        } else if (primary != null && "frozen".equals(primary.getBillingStatus())) {
            status = "expired";
        } else if (plan != null && plan.getPriceDayKopecks() > 0) {
            status = "paid";
        } else {
            status = "active";
        }
        String vkId = userIdentityRepository.findByUserIdOrderByCreatedAtAsc(user.getId()).stream()
                .filter(identity -> "vk".equals(identity.getProvider()))
                .map(UserIdentityEntity::getProviderUserId)
                .findFirst()
                .orElse(null);
        Instant lastActivity = user.getLastActivityAt() != null ? user.getLastActivityAt() : user.getUpdatedAt();
        return new AccountDtos.MemberRow(
                user.getId(),
                user.getCabinetId(),
                vkId,
                user.getName(),
                user.getEmail(),
                user.getCreatedAt(),
                plan == null ? "free" : plan.getCode(),
                status,
                balance,
                spent,
                channels,
                lastActivity,
                admin);
    }

    private long succeededPayments(UUID userId) {
        long total = 0;
        for (WorkspaceEntity workspace : workspaceRepository.findByOwnerUserIdAndDeletedAtIsNull(userId)) {
            for (PaymentEntity payment : paymentRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspace.getId())) {
                if ("succeeded".equals(payment.getStatus())) {
                    total += payment.getAmountKopecks();
                }
            }
        }
        return total;
    }

    private static boolean matches(AccountDtos.MemberRow row, String query) {
        return contains(row.name(), query)
                || contains(row.email(), query)
                || contains(row.vkId(), query)
                || contains(row.userId() == null ? null : row.userId().toString(), query)
                || contains(row.cabinetId() == null ? null : row.cabinetId().toString(), query);
    }

    private static boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }

    private static void sortRows(List<AccountDtos.MemberRow> rows, String sort, String order) {
        String key = sort == null || sort.isBlank() ? "registeredAt" : sort;
        Comparator<AccountDtos.MemberRow> comparator =
                switch (key) {
                    case "name" -> Comparator.comparing(
                            row -> row.name() == null ? "" : row.name(), String.CASE_INSENSITIVE_ORDER);
                    case "email" -> Comparator.comparing(
                            row -> row.email() == null ? "" : row.email(), String.CASE_INSENSITIVE_ORDER);
                    case "balance" -> Comparator.comparingLong(AccountDtos.MemberRow::balanceKopecks);
                    case "spent" -> Comparator.comparingLong(AccountDtos.MemberRow::spentKopecks);
                    case "channels" -> Comparator.comparingInt(AccountDtos.MemberRow::channelCount);
                    case "lastActivity" -> Comparator.comparing(
                            row -> row.lastActivityAt() == null ? Instant.EPOCH : row.lastActivityAt());
                    case "cabinetId" -> Comparator.comparing(row -> row.cabinetId() == null ? 0L : row.cabinetId());
                    default -> Comparator.comparing(
                            row -> row.registeredAt() == null ? Instant.EPOCH : row.registeredAt());
                };
        if (!"asc".equalsIgnoreCase(order)) {
            comparator = comparator.reversed();
        }
        rows.sort(comparator);
    }
}
