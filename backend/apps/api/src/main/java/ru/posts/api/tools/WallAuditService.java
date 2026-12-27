package ru.posts.api.tools;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.tools.WallAuditDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.WallAuditFindingEntity;
import ru.posts.persistence.entity.WallAuditJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.WallAuditFindingRepository;
import ru.posts.persistence.repository.WallAuditJobRepository;

@Service
@Profile("!openapi")
public class WallAuditService {

    static final List<String> OPEN_STATUSES =
            List.of("queued", "running", "paused", "paused_rate_limit", "paused_captcha", "paused_daily_limit");
    static final Set<Integer> DAILY_LIMITS = Set.of(100, 200, 500, 1000, 1500, 2000);

    private final WorkspaceAccessService access;
    private final ChannelRepository channelRepository;
    private final WallAuditJobRepository jobRepository;
    private final WallAuditFindingRepository findingRepository;

    public WallAuditService(
            WorkspaceAccessService access,
            ChannelRepository channelRepository,
            WallAuditJobRepository jobRepository,
            WallAuditFindingRepository findingRepository) {
        this.access = access;
        this.channelRepository = channelRepository;
        this.jobRepository = jobRepository;
        this.findingRepository = findingRepository;
    }

    public WallAuditDtos.CurrentResponse current(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.view");
        WallAuditDtos.Job job = jobRepository
                .findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(workspaceId, OPEN_STATUSES)
                .or(() -> jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                        .findFirst())
                .map(this::toJob)
                .orElse(null);
        return new WallAuditDtos.CurrentResponse(job);
    }

    @Transactional
    public WallAuditDtos.Job start(UUID userId, UUID workspaceId, WallAuditDtos.StartRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        WallAuditJobEntity open = jobRepository
                .findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(workspaceId, OPEN_STATUSES)
                .orElse(null);
        if (open != null) {
            if (open.getStatus().startsWith("paused")) {
                applySettings(open, request, true);
                pruneStaleFindings(open);
                return resume(userId, workspaceId);
            }
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ProblemCodes.CONFLICT,
                    "Обход уже запущен. Остановите текущую задачу перед новым запуском.");
        }
        ValidatedSettings settings = validateSettings(workspaceId, request);
        pruneStaleFindings(workspaceId, settings.words(), settings.searchAds(), settings.postedFrom());
        WallAuditJobEntity job = new WallAuditJobEntity();
        job.setWorkspaceId(workspaceId);
        job.setCreatedBy(userId);
        job.setStatus("queued");
        applyValidated(job, settings);
        job.setCommunitiesChecked(0);
        job.setCommunitiesCheckedToday(0);
        job.setFindingsCount(0);
        job.setCursorChannelIndex(0);
        job.setCursorWallOffset(0);
        job.setCheckedChannelIds(List.of());
        job.setCreatedAt(Instant.now());
        job.setUpdatedAt(Instant.now());
        return toJob(jobRepository.save(job));
    }

    @Transactional
    public WallAuditDtos.Job saveSettings(UUID userId, UUID workspaceId, WallAuditDtos.StartRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        WallAuditJobEntity job = jobRepository
                .findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(workspaceId, OPEN_STATUSES)
                .or(() -> jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                        .findFirst())
                .orElse(null);
        ValidatedSettings settings = validateSettings(workspaceId, request);
        if (job == null) {
            job = new WallAuditJobEntity();
            job.setWorkspaceId(workspaceId);
            job.setCreatedBy(userId);
            job.setStatus("succeeded");
            job.setCreatedAt(Instant.now());
            job.setFinishedAt(Instant.now());
        } else if ("queued".equals(job.getStatus()) || "running".equals(job.getStatus())) {
            throw new ApiException(
                    HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Остановите обход, чтобы сохранить новые настройки");
        }
        applyValidated(job, settings);
        job.setUpdatedAt(Instant.now());
        pruneStaleFindings(workspaceId, settings.words(), settings.searchAds(), settings.postedFrom());
        return toJob(jobRepository.save(job));
    }

    @Transactional
    public WallAuditDtos.Job pause(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        WallAuditJobEntity job = requireOpen(workspaceId);
        job.setPauseRequested(true);
        if ("queued".equals(job.getStatus()) || job.getStatus().startsWith("paused")) {
            job.setStatus("paused");
            job.setErrorMessage("Обход поставлен на паузу");
        }
        job.setUpdatedAt(Instant.now());
        return toJob(jobRepository.save(job));
    }

    @Transactional
    public WallAuditDtos.Job resume(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        WallAuditJobEntity job = requireOpen(workspaceId);
        if (!job.getStatus().startsWith("paused")) {
            throw new ApiException(
                    HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Возобновить можно только приостановленный обход");
        }
        job.setStatus("queued");
        job.setPauseRequested(false);
        job.setCancelRequested(false);
        job.setErrorCode(null);
        job.setErrorMessage(null);
        job.setUpdatedAt(Instant.now());
        pruneStaleFindings(job);
        return toJob(jobRepository.save(job));
    }

    @Transactional
    public WallAuditDtos.Job stop(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        return pause(userId, workspaceId);
    }

    @Transactional
    public WallAuditDtos.Job reset(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        WallAuditJobEntity job = jobRepository
                .findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(workspaceId, OPEN_STATUSES)
                .or(() -> jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                        .findFirst())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Обход не найден"));
        job.setStatus("queued");
        job.setPauseRequested(false);
        job.setCancelRequested(false);
        job.setCursorChannelIndex(0);
        job.setCursorWallOffset(0);
        job.setCommunitiesChecked(0);
        job.setCheckedChannelIds(List.of());
        job.setErrorCode(null);
        job.setErrorMessage(null);
        job.setFinishedAt(null);
        job.setStartedAt(null);
        job.setUpdatedAt(Instant.now());
        return toJob(jobRepository.save(job));
    }

    public WallAuditDtos.FindingList findings(
            UUID userId, UUID workspaceId, String month, String sort, Integer limit, Integer offset) {
        access.requirePermission(workspaceId, userId, "channels.view");
        Instant from = Instant.EPOCH;
        Instant to = Instant.parse("9999-12-31T00:00:00Z");
        if (month != null && !month.isBlank() && !"all".equals(month)) {
            YearMonth yearMonth = YearMonth.parse(month);
            from = yearMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
            to = yearMonth.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        }
        int size = limit == null ? 25 : Math.min(Math.max(limit, 1), 100);
        int skip = offset == null ? 0 : Math.max(offset, 0);
        Sort order = "oldest".equals(sort)
                ? Sort.by("postedAt").ascending()
                : Sort.by("postedAt").descending();
        List<WallAuditFindingEntity> rows =
                findingRepository.search(workspaceId, "pending", from, to, PageRequest.of(skip / size, size, order));
        long total = findingRepository.countSearch(workspaceId, "pending", from, to);
        return new WallAuditDtos.FindingList(rows.stream().map(this::toFinding).toList(), total, months(workspaceId));
    }

    @Transactional
    public WallAuditDtos.ActionResponse hide(UUID userId, UUID workspaceId, WallAuditDtos.FindingIdsRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        int updated = 0;
        for (WallAuditFindingEntity finding : resolveFindings(workspaceId, request, false)) {
            if (!"pending".equals(finding.getStatus())) {
                continue;
            }
            finding.setStatus("hidden");
            finding.setUpdatedAt(Instant.now());
            findingRepository.save(finding);
            updated++;
        }
        return new WallAuditDtos.ActionResponse(
                updated, current(userId, workspaceId).job());
    }

    @Transactional
    public WallAuditDtos.ActionResponse queueDelete(
            UUID userId, UUID workspaceId, WallAuditDtos.FindingIdsRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        if (request == null || !Boolean.TRUE.equals(request.confirm())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Подтвердите удаление постов");
        }
        boolean skipAds = Boolean.TRUE.equals(request.skipAds());
        int updated = 0;
        List<String> queued = new ArrayList<>();
        for (WallAuditFindingEntity finding : resolveFindings(workspaceId, request, true)) {
            if (!"pending".equals(finding.getStatus())) {
                continue;
            }
            if (skipAds && finding.isAd()) {
                continue;
            }
            finding.setStatus("delete_queued");
            finding.setUpdatedAt(Instant.now());
            findingRepository.save(finding);
            queued.add(finding.getId().toString());
            updated++;
        }
        WallAuditJobEntity job = jobRepository
                .findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(workspaceId, OPEN_STATUSES)
                .or(() -> jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                        .findFirst())
                .orElse(null);
        if (job != null && updated > 0) {
            job.setDeleteRequested(true);
            job.setDeleteSkipAds(skipAds);
            List<String> ids = new ArrayList<>(job.getDeleteFindingIds());
            ids.addAll(queued);
            job.setDeleteFindingIds(ids);
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
        }
        return new WallAuditDtos.ActionResponse(updated, job == null ? null : toJob(job));
    }

    @Transactional
    public WallAuditDtos.ActionResponse clearTable(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        int updated = 0;
        for (WallAuditFindingEntity finding : findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending")) {
            if (isAdFinding(finding)) {
                continue;
            }
            finding.setStatus("hidden");
            finding.setUpdatedAt(Instant.now());
            findingRepository.save(finding);
            updated++;
        }
        return new WallAuditDtos.ActionResponse(
                updated, current(userId, workspaceId).job());
    }

    static boolean isAdFinding(WallAuditFindingEntity finding) {
        if (finding.isAd()) {
            return true;
        }
        String erid = finding.getErid();
        return erid != null && !erid.isBlank();
    }

    List<ChannelEntity> resolveChannels(UUID workspaceId, String scope, List<UUID> selected) {
        List<ChannelEntity> vk = new ArrayList<>();
        for (ChannelEntity channel : channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)) {
            if (!"vk".equals(channel.getNetwork()) || "profile".equals(channel.getType())) {
                continue;
            }
            vk.add(channel);
        }
        vk.sort(Comparator.comparing(channel -> channel.getId().toString()));
        if ("all".equals(scope)) {
            return vk;
        }
        Set<UUID> wanted = selected == null ? Set.of() : new LinkedHashSet<>(selected);
        return vk.stream().filter(channel -> wanted.contains(channel.getId())).toList();
    }

    private ValidatedSettings validateSettings(UUID workspaceId, WallAuditDtos.StartRequest request) {
        if (request == null || request.dailyLimit() == null || !DAILY_LIMITS.contains(request.dailyLimit())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Выберите дневной лимит обхода");
        }
        String scope = request.scope() == null ? "all" : request.scope().trim().toLowerCase(Locale.ROOT);
        if (!scope.equals("all") && !scope.equals("selected")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Укажите охват сообществ");
        }
        List<String> words = WallAuditMatcher.parseTriggerWords(request.triggerWords());
        boolean searchAds = Boolean.TRUE.equals(request.searchAds());
        if (words.isEmpty() && !searchAds) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Укажите триггерные слова или включите поиск рекламных постов");
        }
        List<ChannelEntity> channels = resolveChannels(workspaceId, scope, request.channelIds());
        if (channels.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Нет подключённых сообществ VK для обхода");
        }
        return new ValidatedSettings(
                scope,
                channels.stream().map(channel -> channel.getId().toString()).toList(),
                words,
                searchAds,
                request.dailyLimit(),
                parsePostedFrom(request.postedFrom()),
                channels.size());
    }

    private void applySettings(WallAuditJobEntity job, WallAuditDtos.StartRequest request, boolean required) {
        if (request == null) {
            if (required
                    && (job.getTriggerWords() == null || job.getTriggerWords().isEmpty())
                    && !job.isSearchAds()) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        ProblemCodes.VALIDATION_FAILED,
                        "Укажите триггерные слова или включите поиск рекламных постов");
            }
            return;
        }
        applyValidated(job, validateSettings(job.getWorkspaceId(), request));
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
    }

    private void applyValidated(WallAuditJobEntity job, ValidatedSettings settings) {
        boolean channelsChanged = !settings.channelIds().equals(job.getChannelIds());
        job.setScope(settings.scope());
        job.setChannelIds(settings.channelIds());
        job.setTriggerWords(settings.words());
        job.setSearchAds(settings.searchAds());
        job.setDailyLimit(settings.dailyLimit());
        job.setPostedFrom(settings.postedFrom());
        job.setCommunitiesTotal(settings.communitiesTotal());
        if (channelsChanged) {
            job.setCursorChannelIndex(0);
            job.setCursorWallOffset(0);
            job.setCommunitiesChecked(0);
            job.setCheckedChannelIds(List.of());
        }
    }

    private void pruneStaleFindings(WallAuditJobEntity job) {
        pruneStaleFindings(job.getWorkspaceId(), job.getTriggerWords(), job.isSearchAds(), job.getPostedFrom());
    }

    void pruneStaleFindings(UUID workspaceId, List<String> words, boolean searchAds, LocalDate postedFrom) {
        Instant cutoff =
                postedFrom == null ? Instant.EPOCH : postedFrom.atStartOfDay().toInstant(ZoneOffset.UTC);
        for (WallAuditFindingEntity finding : findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending")) {
            boolean tooOld =
                    finding.getPostedAt() != null && finding.getPostedAt().isBefore(cutoff);
            boolean relevant = WallAuditMatcher.findingStillRelevant(
                    finding.getPostText(), finding.getTriggerWord(), finding.isAd(), words, searchAds);
            if (tooOld || !relevant) {
                findingRepository.delete(finding);
            }
        }
    }

    private record ValidatedSettings(
            String scope,
            List<String> channelIds,
            List<String> words,
            boolean searchAds,
            int dailyLimit,
            LocalDate postedFrom,
            int communitiesTotal) {}

    static LocalDate parsePostedFrom(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDate.now(ZoneOffset.UTC).minusYears(1);
        }
        try {
            LocalDate date = LocalDate.parse(raw.trim());
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            if (date.isAfter(today)) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Дата начала не может быть в будущем");
            }
            return date;
        } catch (DateTimeParseException ex) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Укажите дату начала в формате ГГГГ-ММ-ДД");
        }
    }

    private List<WallAuditFindingEntity> resolveFindings(
            UUID workspaceId, WallAuditDtos.FindingIdsRequest request, boolean allowAll) {
        if (request != null && Boolean.TRUE.equals(request.allActive()) && allowAll) {
            return findingRepository.search(
                    workspaceId,
                    "pending",
                    Instant.EPOCH,
                    Instant.parse("9999-12-31T00:00:00Z"),
                    PageRequest.of(0, 5000));
        }
        List<UUID> ids = request == null || request.ids() == null ? List.of() : request.ids();
        if (ids.isEmpty() && allowAll && request != null && Boolean.TRUE.equals(request.skipAds())) {
            return findingRepository.search(
                    workspaceId,
                    "pending",
                    Instant.EPOCH,
                    Instant.parse("9999-12-31T00:00:00Z"),
                    PageRequest.of(0, 5000));
        }
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Выберите посты");
        }
        return findingRepository.findByWorkspaceIdAndIdIn(workspaceId, ids);
    }

    private WallAuditJobEntity requireOpen(UUID workspaceId) {
        return jobRepository
                .findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(workspaceId, OPEN_STATUSES)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Обход не найден"));
    }

    private List<String> months(UUID workspaceId) {
        LinkedHashSet<String> months = new LinkedHashSet<>();
        findingRepository.postedAtForStatus(workspaceId, "pending").stream()
                .sorted((a, b) -> b.compareTo(a))
                .forEach(instant -> months.add(
                        YearMonth.from(instant.atZone(ZoneOffset.UTC)).toString()));
        return new ArrayList<>(months);
    }

    WallAuditDtos.Job toJob(WallAuditJobEntity job) {
        List<UUID> channelIds =
                job.getChannelIds().stream().map(UUID::fromString).toList();
        int pending = (int) findingRepository.countByWorkspaceIdAndStatus(job.getWorkspaceId(), "pending");
        int remaining = Math.max(job.getCommunitiesTotal() - job.getCommunitiesChecked(), 0);
        return new WallAuditDtos.Job(
                job.getId(),
                job.getWorkspaceId(),
                job.getStatus(),
                job.getScope(),
                channelIds,
                job.getTriggerWords(),
                job.isSearchAds(),
                job.getDailyLimit(),
                job.getCommunitiesTotal(),
                job.getCommunitiesChecked(),
                remaining,
                job.getCommunitiesCheckedToday(),
                job.getFindingsCount(),
                pending,
                job.isCancelRequested(),
                job.isPauseRequested(),
                job.isDeleteRequested(),
                job.getErrorCode(),
                job.getErrorMessage(),
                job.getCreatedAt(),
                job.getStartedAt(),
                job.getFinishedAt(),
                job.getPostedFrom() == null ? null : job.getPostedFrom().toString(),
                job.getCursorChannelIndex(),
                job.getCheckedChannelIds());
    }

    private WallAuditDtos.Finding toFinding(WallAuditFindingEntity finding) {
        return new WallAuditDtos.Finding(
                finding.getId(),
                finding.getChannelId(),
                finding.getCommunityTitle(),
                finding.getCommunityUrl(),
                finding.getPostUrl(),
                finding.getPostText(),
                finding.getTriggerWord(),
                finding.isAd(),
                finding.getErid(),
                finding.getPostedAt(),
                finding.getStatus());
    }
}
