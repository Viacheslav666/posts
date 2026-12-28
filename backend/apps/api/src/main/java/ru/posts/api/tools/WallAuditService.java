package ru.posts.api.tools;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import ru.posts.persistence.entity.WallAuditGroupProgressEntity;
import ru.posts.persistence.entity.WallAuditJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.WallAuditFindingRepository;
import ru.posts.persistence.repository.WallAuditGroupProgressRepository;
import ru.posts.persistence.repository.WallAuditJobRepository;

@Service
@Profile("!openapi")
public class WallAuditService {

    static final List<String> OPEN_STATUSES =
            List.of("queued", "running", "paused", "paused_rate_limit", "paused_captcha", "paused_daily_limit");
    static final Set<Integer> DAILY_LIMITS = Set.of(100, 200, 500, 1000, 1500, 2000);
    static final List<String> TABLE_STATUSES =
            List.of("pending", "delete_queued", "deleting", "deleted", "delete_failed");
    static final int FINDINGS_PAGE_SIZE_MAX = 1000;
    static final List<String> RETRYABLE_DELETE_STATUSES = List.of("pending", "delete_failed");
    static final List<String> QUEUED_DELETE_STATUSES = List.of("delete_queued", "deleting");

    private final WorkspaceAccessService access;
    private final ChannelRepository channelRepository;
    private final WallAuditJobRepository jobRepository;
    private final WallAuditFindingRepository findingRepository;
    private final WallAuditGroupProgressRepository progressRepository;

    public WallAuditService(
            WorkspaceAccessService access,
            ChannelRepository channelRepository,
            WallAuditJobRepository jobRepository,
            WallAuditFindingRepository findingRepository,
            WallAuditGroupProgressRepository progressRepository) {
        this.access = access;
        this.channelRepository = channelRepository;
        this.jobRepository = jobRepository;
        this.findingRepository = findingRepository;
        this.progressRepository = progressRepository;
    }

    public WallAuditDtos.CurrentResponse current(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.view");
        WallAuditDtos.Job job = latestJob(workspaceId).map(this::toJob).orElse(null);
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
                applyRunSelection(open, request);
                markAlreadyChecked(open);
                return resume(userId, workspaceId);
            }
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ProblemCodes.CONFLICT,
                    "Обход уже запущен. Остановите текущую задачу перед новым запуском.");
        }
        ValidatedSettings settings = validateSettings(workspaceId, request);
        pruneStaleFindings(
                workspaceId, settings.words(), settings.searchAds(), settings.postedFrom(), settings.postedTo());
        WallAuditJobEntity previous = latestJob(workspaceId).orElse(null);
        WallAuditJobEntity job = new WallAuditJobEntity();
        job.setWorkspaceId(workspaceId);
        job.setCreatedBy(userId);
        job.setStatus("queued");
        if (previous != null) {
            job.setExcludedChannelIds(previous.getExcludedChannelIds());
        }
        applyValidated(job, settings);
        applyRunSelection(job, request);
        job.setCommunitiesChecked(0);
        job.setCommunitiesCheckedToday(0);
        job.setFindingsCount(0);
        job.setCursorChannelIndex(0);
        job.setCursorWallOffset(0);
        job.setCheckedChannelIds(List.of());
        markAlreadyChecked(job);
        job.setCreatedAt(Instant.now());
        job.setUpdatedAt(Instant.now());
        return toJob(jobRepository.save(job));
    }

    @Transactional
    public WallAuditDtos.Job saveSettings(UUID userId, UUID workspaceId, WallAuditDtos.StartRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        WallAuditJobEntity job = latestJob(workspaceId).orElse(null);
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
        job.setRunChannelIds(List.of());
        job.setUpdatedAt(Instant.now());
        pruneStaleFindings(
                workspaceId, settings.words(), settings.searchAds(), settings.postedFrom(), settings.postedTo());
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
        WallAuditJobEntity job = latestJob(workspaceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Обход не найден"));
        resetGroupProgress(workspaceId);
        job.setStatus("queued");
        job.setPauseRequested(false);
        job.setCancelRequested(false);
        job.setCursorChannelIndex(0);
        job.setCursorWallOffset(0);
        job.setCommunitiesChecked(0);
        job.setCheckedChannelIds(List.of());
        job.setRunChannelIds(List.of());
        job.setErrorCode(null);
        job.setErrorMessage(null);
        job.setFinishedAt(null);
        job.setStartedAt(null);
        job.setUpdatedAt(Instant.now());
        return toJob(jobRepository.save(job));
    }

    public WallAuditDtos.GroupList groups(
            UUID userId, UUID workspaceId, String query, String status, Integer limit, Integer offset) {
        access.requirePermission(workspaceId, userId, "channels.view");
        WallAuditJobEntity job = latestJob(workspaceId).orElse(null);
        LocalDate postedFrom = job == null || job.getPostedFrom() == null
                ? LocalDate.now(ZoneOffset.UTC).minusYears(1)
                : job.getPostedFrom();
        List<ChannelEntity> robotChannels = robotChannels(workspaceId, job);
        Map<UUID, WallAuditGroupProgressEntity> progress = progressByChannel(workspaceId);
        String scanningId = scanningChannelId(job);
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String filter =
                status == null || status.isBlank() ? "all" : status.trim().toLowerCase(Locale.ROOT);
        List<WallAuditDtos.Group> matched = new ArrayList<>();
        List<UUID> uncheckedIds = new ArrayList<>();
        for (ChannelEntity channel : robotChannels) {
            WallAuditDtos.Group group = toGroup(channel, progress.get(channel.getId()), postedFrom, scanningId);
            if (!needle.isEmpty() && !matchesQuery(channel, needle)) {
                continue;
            }
            if ("checked".equals(filter) && !"checked".equals(group.status())) {
                continue;
            }
            if ("unchecked".equals(filter) && "checked".equals(group.status())) {
                continue;
            }
            matched.add(group);
            if (!"checked".equals(group.status())) {
                uncheckedIds.add(channel.getId());
            }
        }
        int size = limit == null ? 25 : Math.min(Math.max(limit, 1), 100);
        int skip = offset == null ? 0 : Math.max(offset, 0);
        int from = Math.min(skip, matched.size());
        int to = Math.min(from + size, matched.size());
        return new WallAuditDtos.GroupList(
                matched.subList(from, to), matched.size(), uncheckedIds, availableGroups(workspaceId, robotChannels));
    }

    @Transactional
    public WallAuditDtos.GroupList excludeGroups(
            UUID userId, UUID workspaceId, WallAuditDtos.ChannelIdsRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        requireIdle(workspaceId);
        List<UUID> ids = request == null || request.channelIds() == null ? List.of() : request.channelIds();
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Выберите группы");
        }
        WallAuditJobEntity job = ensureJob(userId, workspaceId);
        LinkedHashSet<String> excluded = new LinkedHashSet<>(job.getExcludedChannelIds());
        for (UUID id : ids) {
            excluded.add(id.toString());
        }
        job.setExcludedChannelIds(new ArrayList<>(excluded));
        if ("selected".equals(job.getScope())) {
            List<String> remaining = new ArrayList<>();
            Set<String> remove = ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.toSet());
            for (String channelId : job.getChannelIds()) {
                if (!remove.contains(channelId)) {
                    remaining.add(channelId);
                }
            }
            job.setChannelIds(remaining);
        }
        refreshRobotTotals(job);
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
        return groups(userId, workspaceId, null, "all", 25, 0);
    }

    @Transactional
    public WallAuditDtos.GroupList includeGroups(
            UUID userId, UUID workspaceId, WallAuditDtos.ChannelIdsRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        requireIdle(workspaceId);
        List<UUID> ids = request == null || request.channelIds() == null ? List.of() : request.channelIds();
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Выберите группы");
        }
        WallAuditJobEntity job = ensureJob(userId, workspaceId);
        Set<String> add =
                ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        List<String> excluded = new ArrayList<>();
        for (String channelId : job.getExcludedChannelIds()) {
            if (!add.contains(channelId)) {
                excluded.add(channelId);
            }
        }
        job.setExcludedChannelIds(excluded);
        if ("selected".equals(job.getScope())) {
            LinkedHashSet<String> selected = new LinkedHashSet<>(job.getChannelIds());
            selected.addAll(add);
            job.setChannelIds(new ArrayList<>(selected));
        }
        refreshRobotTotals(job);
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
        return groups(userId, workspaceId, null, "all", 25, 0);
    }

    @Transactional
    public WallAuditDtos.ActionResponse resetGroupProgress(
            UUID userId, UUID workspaceId, WallAuditDtos.ConfirmRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        requireConfirm(request, "Подтвердите очистку данных о проверках");
        requireIdle(workspaceId);
        resetGroupProgress(workspaceId);
        WallAuditJobEntity job = latestJob(workspaceId).orElse(null);
        if (job != null) {
            job.setCheckedChannelIds(List.of());
            job.setCommunitiesChecked(0);
            job.setCursorChannelIndex(0);
            job.setCursorWallOffset(0);
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
        }
        return new WallAuditDtos.ActionResponse(0, job == null ? null : toJob(job));
    }

    @Transactional
    public WallAuditDtos.ActionResponse clearResults(
            UUID userId, UUID workspaceId, WallAuditDtos.ConfirmRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        requireConfirm(request, "Подтвердите очистку результатов проверки");
        requireIdle(workspaceId);
        int updated = findingRepository.findByWorkspaceId(workspaceId).size();
        findingRepository.deleteByWorkspaceId(workspaceId);
        resetGroupProgress(workspaceId);
        WallAuditJobEntity job = latestJob(workspaceId).orElse(null);
        if (job != null) {
            job.setCheckedChannelIds(List.of());
            job.setCommunitiesChecked(0);
            job.setFindingsCount(0);
            job.setCursorChannelIndex(0);
            job.setCursorWallOffset(0);
            job.setDeleteRequested(false);
            job.setDeleteFindingIds(List.of());
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
        }
        return new WallAuditDtos.ActionResponse(updated, job == null ? null : toJob(job));
    }

    public WallAuditDtos.FindingList findings(
            UUID userId, UUID workspaceId, String month, String sort, Integer limit, Integer offset, String status) {
        access.requirePermission(workspaceId, userId, "channels.view");
        Instant from = Instant.EPOCH;
        Instant to = Instant.parse("9999-12-31T00:00:00Z");
        if (month != null && !month.isBlank() && !"all".equals(month)) {
            YearMonth yearMonth = YearMonth.parse(month);
            from = yearMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
            to = yearMonth.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        }
        int size = limit == null ? 25 : Math.min(Math.max(limit, 1), FINDINGS_PAGE_SIZE_MAX);
        int skip = offset == null ? 0 : Math.max(offset, 0);
        Sort order = "oldest".equals(sort)
                ? Sort.by("postedAt").ascending()
                : Sort.by("postedAt").descending();
        List<String> statuses = tableStatuses(status);
        List<WallAuditFindingEntity> rows = findingRepository.searchStatuses(
                workspaceId, statuses, from, to, PageRequest.of(skip / size, size, order));
        long total = findingRepository.countSearchStatuses(workspaceId, statuses, from, to);
        return new WallAuditDtos.FindingList(rows.stream().map(this::toFinding).toList(), total, months(workspaceId));
    }

    static List<String> tableStatuses(String status) {
        String filter =
                status == null || status.isBlank() ? "all" : status.trim().toLowerCase(Locale.ROOT);
        return switch (filter) {
            case "pending", "new" -> List.of("pending", "delete_queued", "deleting");
            case "deleted" -> List.of("deleted");
            case "delete_failed", "failed" -> List.of("delete_failed");
            default -> TABLE_STATUSES;
        };
    }

    @Transactional
    public WallAuditDtos.ActionResponse hide(UUID userId, UUID workspaceId, WallAuditDtos.FindingIdsRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        int updated = 0;
        for (WallAuditFindingEntity finding : resolveFindings(workspaceId, request, false)) {
            if (!canHide(finding.getStatus())) {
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
            if (!RETRYABLE_DELETE_STATUSES.contains(finding.getStatus())) {
                continue;
            }
            if (skipAds && finding.isAd()) {
                continue;
            }
            finding.setStatus("delete_queued");
            finding.setDeleteErrorCode(null);
            finding.setDeleteErrorMessage(null);
            finding.setUpdatedAt(Instant.now());
            findingRepository.save(finding);
            queued.add(finding.getId().toString());
            updated++;
        }
        WallAuditJobEntity job = latestJob(workspaceId).orElse(null);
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
    public WallAuditDtos.ActionResponse stopDeletions(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        int updated = 0;
        Instant now = Instant.now();
        for (WallAuditFindingEntity finding :
                findingRepository.findByWorkspaceIdAndStatusIn(workspaceId, QUEUED_DELETE_STATUSES)) {
            finding.setStatus("pending");
            finding.setDeleteErrorCode(null);
            finding.setDeleteErrorMessage(null);
            finding.setUpdatedAt(now);
            findingRepository.save(finding);
            updated++;
        }
        WallAuditJobEntity job = latestJob(workspaceId).orElse(null);
        if (job != null) {
            job.setDeleteRequested(false);
            job.setDeleteFindingIds(List.of());
            job.setUpdatedAt(now);
            jobRepository.save(job);
        }
        return new WallAuditDtos.ActionResponse(updated, job == null ? null : toJob(job));
    }

    @Transactional
    public WallAuditDtos.ActionResponse clearTable(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        int updated = 0;
        for (WallAuditFindingEntity finding :
                findingRepository.findByWorkspaceIdAndStatusIn(workspaceId, TABLE_STATUSES)) {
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

    @Transactional
    public WallAuditDtos.ActionResponse hideDeleted(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        int updated = 0;
        for (WallAuditFindingEntity finding : findingRepository.findByWorkspaceIdAndStatus(workspaceId, "deleted")) {
            finding.setStatus("hidden");
            finding.setUpdatedAt(Instant.now());
            findingRepository.save(finding);
            updated++;
        }
        return new WallAuditDtos.ActionResponse(
                updated, current(userId, workspaceId).job());
    }

    static boolean canHide(String status) {
        return TABLE_STATUSES.contains(status);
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
        WallAuditJobEntity existing = latestJob(workspaceId).orElse(null);
        List<ChannelEntity> channels = resolveChannels(workspaceId, scope, request.channelIds());
        channels = withoutExcluded(channels, existing == null ? List.of() : existing.getExcludedChannelIds());
        if (channels.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Нет подключённых сообществ VK для обхода");
        }
        LocalDate postedFrom = parsePostedFrom(request.postedFrom());
        LocalDate postedTo = parsePostedTo(request.postedTo(), postedFrom);
        return new ValidatedSettings(
                scope,
                channels.stream().map(channel -> channel.getId().toString()).toList(),
                words,
                searchAds,
                request.dailyLimit(),
                postedFrom,
                postedTo,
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
        job.setPostedTo(settings.postedTo());
        job.setCommunitiesTotal(settings.communitiesTotal());
        if (channelsChanged) {
            job.setCursorChannelIndex(0);
            job.setCursorWallOffset(0);
            job.setCommunitiesChecked(0);
            job.setCheckedChannelIds(List.of());
        }
    }

    private void applyRunSelection(WallAuditJobEntity job, WallAuditDtos.StartRequest request) {
        List<UUID> selected =
                request == null || request.scanChannelIds() == null ? List.of() : request.scanChannelIds();
        if (selected.isEmpty()) {
            job.setRunChannelIds(List.of());
            job.setCommunitiesTotal(job.getChannelIds().size());
            return;
        }
        Set<String> allowed = new LinkedHashSet<>(job.getChannelIds());
        List<String> run = new ArrayList<>();
        for (UUID id : selected) {
            String value = id.toString();
            if (allowed.contains(value) && !run.contains(value)) {
                run.add(value);
            }
        }
        if (run.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Выберите группы для проверки");
        }
        job.setRunChannelIds(run);
        job.setCommunitiesTotal(run.size());
        job.setCursorChannelIndex(0);
        job.setCursorWallOffset(0);
        job.setCommunitiesChecked(0);
        job.setCheckedChannelIds(List.of());
        resetProgressFor(job.getWorkspaceId(), run);
    }

    private void markAlreadyChecked(WallAuditJobEntity job) {
        if (job.getRunChannelIds() != null && !job.getRunChannelIds().isEmpty()) {
            return;
        }
        Map<UUID, WallAuditGroupProgressEntity> progress = progressByChannel(job.getWorkspaceId());
        LinkedHashSet<String> checked = new LinkedHashSet<>();
        for (String channelId : job.scanChannelIds()) {
            WallAuditGroupProgressEntity row = progress.get(UUID.fromString(channelId));
            if (WallAuditProgress.fullyChecked(row, job.getPostedFrom())) {
                checked.add(channelId);
            }
        }
        job.setCheckedChannelIds(new ArrayList<>(checked));
        job.setCommunitiesChecked(checked.size());
    }

    private void pruneStaleFindings(WallAuditJobEntity job) {
        pruneStaleFindings(
                job.getWorkspaceId(), job.getTriggerWords(), job.isSearchAds(), job.getPostedFrom(), job.getPostedTo());
    }

    void pruneStaleFindings(
            UUID workspaceId, List<String> words, boolean searchAds, LocalDate postedFrom, LocalDate postedTo) {
        Instant cutoff =
                postedFrom == null ? Instant.EPOCH : postedFrom.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant endExclusive = postedTo == null
                ? Instant.parse("9999-12-31T00:00:00Z")
                : postedTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        for (WallAuditFindingEntity finding : findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending")) {
            boolean tooOld =
                    finding.getPostedAt() != null && finding.getPostedAt().isBefore(cutoff);
            boolean tooNew =
                    finding.getPostedAt() != null && !finding.getPostedAt().isBefore(endExclusive);
            boolean relevant = WallAuditMatcher.findingStillRelevant(
                    finding.getPostText(), finding.getTriggerWord(), finding.isAd(), words, searchAds);
            if (tooOld || tooNew || !relevant) {
                findingRepository.delete(finding);
            }
        }
    }

    void pruneStaleFindings(UUID workspaceId, List<String> words, boolean searchAds, LocalDate postedFrom) {
        pruneStaleFindings(workspaceId, words, searchAds, postedFrom, null);
    }

    private record ValidatedSettings(
            String scope,
            List<String> channelIds,
            List<String> words,
            boolean searchAds,
            int dailyLimit,
            LocalDate postedFrom,
            LocalDate postedTo,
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

    static LocalDate parsePostedTo(String raw, LocalDate postedFrom) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(raw.trim());
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            if (date.isAfter(today)) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        ProblemCodes.VALIDATION_FAILED,
                        "Дата окончания не может быть в будущем");
            }
            if (postedFrom != null && date.isBefore(postedFrom)) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        ProblemCodes.VALIDATION_FAILED,
                        "Дата окончания не может быть раньше даты начала");
            }
            return date;
        } catch (DateTimeParseException ex) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Укажите дату окончания в формате ГГГГ-ММ-ДД");
        }
    }

    private List<WallAuditFindingEntity> resolveFindings(
            UUID workspaceId, WallAuditDtos.FindingIdsRequest request, boolean allowAll) {
        if (request != null && Boolean.TRUE.equals(request.allActive()) && allowAll) {
            return findingRepository.searchStatuses(
                    workspaceId,
                    RETRYABLE_DELETE_STATUSES,
                    Instant.EPOCH,
                    Instant.parse("9999-12-31T00:00:00Z"),
                    PageRequest.of(0, 5000));
        }
        List<UUID> ids = request == null || request.ids() == null ? List.of() : request.ids();
        if (ids.isEmpty() && allowAll && request != null && Boolean.TRUE.equals(request.skipAds())) {
            return findingRepository.searchStatuses(
                    workspaceId,
                    RETRYABLE_DELETE_STATUSES,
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

    private java.util.Optional<WallAuditJobEntity> latestJob(UUID workspaceId) {
        return jobRepository
                .findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(workspaceId, OPEN_STATUSES)
                .or(() -> jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                        .findFirst());
    }

    private List<String> months(UUID workspaceId) {
        LinkedHashSet<String> months = new LinkedHashSet<>();
        findingRepository.postedAtForStatuses(workspaceId, TABLE_STATUSES).stream()
                .sorted((a, b) -> b.compareTo(a))
                .forEach(instant -> months.add(
                        YearMonth.from(instant.atZone(ZoneOffset.UTC)).toString()));
        return new ArrayList<>(months);
    }

    WallAuditDtos.Job toJob(WallAuditJobEntity job) {
        List<UUID> channelIds =
                job.getChannelIds().stream().map(UUID::fromString).toList();
        int pending = (int) findingRepository.countByWorkspaceIdAndStatus(job.getWorkspaceId(), "pending");
        int total = displayedCommunitiesTotal(job);
        int remaining = Math.max(total - job.getCommunitiesChecked(), 0);
        return new WallAuditDtos.Job(
                job.getId(),
                job.getWorkspaceId(),
                job.getStatus(),
                job.getScope(),
                channelIds,
                job.getTriggerWords(),
                job.isSearchAds(),
                job.getDailyLimit(),
                total,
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
                job.getCheckedChannelIds(),
                job.getPostedTo() == null ? null : job.getPostedTo().toString(),
                job.getExcludedChannelIds(),
                job.getRunChannelIds());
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
                finding.getStatus(),
                finding.getDeleteErrorCode(),
                finding.getDeleteErrorMessage());
    }

    private int displayedCommunitiesTotal(WallAuditJobEntity job) {
        if (scanOpen(job)) {
            int scanSize = job.scanChannelIds().size();
            return scanSize > 0 ? scanSize : job.getCommunitiesTotal();
        }
        if (job.getRunChannelIds() != null && !job.getRunChannelIds().isEmpty()) {
            return job.getRunChannelIds().size();
        }
        return robotChannels(job.getWorkspaceId(), job).size();
    }

    private List<ChannelEntity> robotChannels(UUID workspaceId, WallAuditJobEntity job) {
        if (job == null) {
            return resolveChannels(workspaceId, "all", List.of());
        }
        String scope = job.getScope() == null ? "all" : job.getScope();
        List<UUID> selected = job.getChannelIds().stream().map(UUID::fromString).toList();
        if (scanOpen(job) || "selected".equals(scope)) {
            List<ChannelEntity> snapshot = resolveChannels(workspaceId, "selected", selected);
            return withoutExcluded(snapshot, job.getExcludedChannelIds());
        }
        List<ChannelEntity> channels = resolveChannels(workspaceId, scope, selected);
        return withoutExcluded(channels, job.getExcludedChannelIds());
    }

    private static boolean scanOpen(WallAuditJobEntity job) {
        return job.getStatus() != null && OPEN_STATUSES.contains(job.getStatus());
    }

    private List<ChannelEntity> withoutExcluded(List<ChannelEntity> channels, List<String> excluded) {
        if (excluded == null || excluded.isEmpty()) {
            return channels;
        }
        Set<String> skip = new LinkedHashSet<>(excluded);
        return channels.stream()
                .filter(channel -> !skip.contains(channel.getId().toString()))
                .toList();
    }

    private Map<UUID, WallAuditGroupProgressEntity> progressByChannel(UUID workspaceId) {
        Map<UUID, WallAuditGroupProgressEntity> map = new LinkedHashMap<>();
        for (WallAuditGroupProgressEntity row : progressRepository.findByWorkspaceId(workspaceId)) {
            map.put(row.getChannelId(), row);
        }
        return map;
    }

    private String scanningChannelId(WallAuditJobEntity job) {
        if (job == null) {
            return null;
        }
        if (!"queued".equals(job.getStatus()) && !"running".equals(job.getStatus())) {
            return null;
        }
        List<String> scanIds = job.scanChannelIds();
        if (job.getCursorChannelIndex() < 0 || job.getCursorChannelIndex() >= scanIds.size()) {
            return null;
        }
        return scanIds.get(job.getCursorChannelIndex());
    }

    private WallAuditDtos.Group toGroup(
            ChannelEntity channel, WallAuditGroupProgressEntity progress, LocalDate postedFrom, String scanningId) {
        String status;
        if (channel.getId().toString().equals(scanningId)) {
            status = "scanning";
        } else if (WallAuditProgress.fullyChecked(progress, postedFrom)) {
            status = "checked";
        } else {
            status = "unchecked";
        }
        return new WallAuditDtos.Group(
                channel.getId(),
                channel.getTitle(),
                WallAuditWorker.communityUrl(channel),
                channel.getUsername(),
                channel.getExternalId(),
                progress == null || progress.getCheckedUntil() == null
                        ? null
                        : progress.getCheckedUntil().toString(),
                progress != null && progress.isWallComplete(),
                status);
    }

    private boolean matchesQuery(ChannelEntity channel, String needle) {
        return contains(channel.getTitle(), needle)
                || contains(channel.getUsername(), needle)
                || contains(channel.getExternalId(), needle);
    }

    private boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private List<WallAuditDtos.GroupCandidate> availableGroups(UUID workspaceId, List<ChannelEntity> robotChannels) {
        Set<UUID> inList = new LinkedHashSet<>();
        for (ChannelEntity channel : robotChannels) {
            inList.add(channel.getId());
        }
        List<WallAuditDtos.GroupCandidate> available = new ArrayList<>();
        for (ChannelEntity channel : resolveChannels(workspaceId, "all", List.of())) {
            if (!inList.contains(channel.getId())) {
                available.add(new WallAuditDtos.GroupCandidate(
                        channel.getId(), channel.getTitle(), WallAuditWorker.communityUrl(channel)));
            }
        }
        return available;
    }

    private WallAuditJobEntity ensureJob(UUID userId, UUID workspaceId) {
        return latestJob(workspaceId).orElseGet(() -> {
            WallAuditJobEntity job = new WallAuditJobEntity();
            job.setWorkspaceId(workspaceId);
            job.setCreatedBy(userId);
            job.setStatus("succeeded");
            job.setScope("all");
            job.setDailyLimit(100);
            job.setPostedFrom(LocalDate.now(ZoneOffset.UTC).minusYears(1));
            job.setCreatedAt(Instant.now());
            job.setFinishedAt(Instant.now());
            job.setUpdatedAt(Instant.now());
            List<ChannelEntity> channels = resolveChannels(workspaceId, "all", List.of());
            job.setChannelIds(
                    channels.stream().map(channel -> channel.getId().toString()).toList());
            job.setCommunitiesTotal(channels.size());
            return jobRepository.save(job);
        });
    }

    private void refreshRobotTotals(WallAuditJobEntity job) {
        List<ChannelEntity> channels = robotChannels(job.getWorkspaceId(), job);
        job.setChannelIds(
                channels.stream().map(channel -> channel.getId().toString()).toList());
        job.setCommunitiesTotal(channels.size());
        job.setCursorChannelIndex(0);
        job.setCursorWallOffset(0);
    }

    private void requireIdle(UUID workspaceId) {
        WallAuditJobEntity job = latestJob(workspaceId).orElse(null);
        if (job != null && ("queued".equals(job.getStatus()) || "running".equals(job.getStatus()))) {
            throw new ApiException(
                    HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Остановите обход, чтобы изменить список групп");
        }
    }

    private void requireConfirm(WallAuditDtos.ConfirmRequest request, String message) {
        if (request == null || !Boolean.TRUE.equals(request.confirm())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, message);
        }
    }

    private void resetGroupProgress(UUID workspaceId) {
        progressRepository.deleteByWorkspaceId(workspaceId);
    }

    private void resetProgressFor(UUID workspaceId, List<String> channelIds) {
        List<UUID> ids = channelIds.stream().map(UUID::fromString).toList();
        for (WallAuditGroupProgressEntity row : progressRepository.findByWorkspaceIdAndChannelIdIn(workspaceId, ids)) {
            progressRepository.delete(row);
        }
    }
}
