package ru.posts.api.tools;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.WallAuditFindingEntity;
import ru.posts.persistence.entity.WallAuditGroupProgressEntity;
import ru.posts.persistence.entity.WallAuditJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.WallAuditFindingRepository;
import ru.posts.persistence.repository.WallAuditGroupProgressRepository;
import ru.posts.persistence.repository.WallAuditJobRepository;

/** Incremental wall audit: one VK page per job per tick, with parallel scans across workspaces. */
@Component
@Profile("!openapi")
public class WallAuditWorker {

    private static final Logger log = LoggerFactory.getLogger(WallAuditWorker.class);
    private static final int PAGE_SIZE = 100;
    static final String VK_DISCONNECTED = "vk_disconnected";
    static final String VK_NETWORK = "vk_network";
    static final long DELETE_PACE_MS = 400;
    static final int TOO_MANY_REQUESTS_RETRIES = 2;
    static final String RATE_LIMIT_REASON = "VK ограничил частоту запросов";

    private final WallAuditJobRepository jobRepository;
    private final WallAuditFindingRepository findingRepository;
    private final WallAuditGroupProgressRepository progressRepository;
    private final ChannelRepository channelRepository;
    private final VkToolsTokenResolver tokens;
    private final VkToolsVkClient vk;
    private final VkToolsProperties properties;
    private final ExecutorService scanPool;
    private final ExecutorService deletePool;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    private final Set<UUID> inFlightDeletes = ConcurrentHashMap.newKeySet();
    private final AtomicInteger roundRobin = new AtomicInteger();
    private LongConsumer sleeper = WallAuditWorker::sleepQuietly;
    private final ConcurrentHashMap<UUID, Long> lastDeleteAtByWorkspace = new ConcurrentHashMap<>();

    public WallAuditWorker(
            WallAuditJobRepository jobRepository,
            WallAuditFindingRepository findingRepository,
            WallAuditGroupProgressRepository progressRepository,
            ChannelRepository channelRepository,
            VkToolsTokenResolver tokens,
            VkToolsVkClient vk,
            VkToolsProperties properties) {
        this.jobRepository = jobRepository;
        this.findingRepository = findingRepository;
        this.progressRepository = progressRepository;
        this.channelRepository = channelRepository;
        this.tokens = tokens;
        this.vk = vk;
        this.properties = properties;
        this.scanPool = Executors.newFixedThreadPool(workerThreads(properties), scanThreadFactory());
        this.deletePool = Executors.newFixedThreadPool(workerThreads(properties), deleteThreadFactory());
    }

    void useSleeper(LongConsumer sleeper) {
        this.sleeper = sleeper == null ? WallAuditWorker::sleepQuietly : sleeper;
    }

    @Scheduled(fixedDelay = 400)
    public void tick() {
        if (!properties.isWorkerEnabled()) {
            return;
        }
        processDeletes(true);
        autoResumeDailyLimits();
        autoResumeDisconnected();
        dispatchActiveScans(true);
    }

    public void processOnce() {
        if (processDeletes(false)) {
            return;
        }
        autoResumeDailyLimits();
        autoResumeDisconnected();
        dispatchActiveScans(false);
    }

    @PreDestroy
    void shutdown() {
        scanPool.shutdownNow();
        deletePool.shutdownNow();
        try {
            scanPool.awaitTermination(2, TimeUnit.SECONDS);
            deletePool.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    void dispatchActiveScans(boolean parallel) {
        List<UUID> jobIds = fairActiveJobIds();
        if (jobIds.isEmpty()) {
            return;
        }
        if (!parallel || jobIds.size() == 1) {
            for (UUID jobId : jobIds) {
                runScan(jobId);
            }
            return;
        }
        List<Future<?>> futures = new ArrayList<>();
        for (UUID jobId : jobIds) {
            futures.add(scanPool.submit(() -> runScan(jobId)));
        }
        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                log.warn("Wall audit parallel scan failed: {}", ex.getMessage());
            }
        }
    }

    List<UUID> fairActiveJobIds() {
        List<WallAuditJobEntity> active = jobRepository.findByStatusInOrderByUpdatedAtAsc(List.of("queued", "running"));
        List<UUID> ids = new ArrayList<>();
        for (WallAuditJobEntity job : active) {
            if (job.getId() != null && !inFlight.contains(job.getId())) {
                ids.add(job.getId());
            }
        }
        if (ids.size() <= 1) {
            return ids;
        }
        int start = Math.floorMod(roundRobin.getAndIncrement(), ids.size());
        List<UUID> rotated = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            rotated.add(ids.get((start + i) % ids.size()));
        }
        return rotated;
    }

    private void runScan(UUID jobId) {
        if (!inFlight.add(jobId)) {
            return;
        }
        try {
            processScan(jobId);
        } finally {
            inFlight.remove(jobId);
        }
    }

    static int workerThreads(VkToolsProperties properties) {
        int configured = properties == null ? 12 : properties.getWallAuditWorkerThreads();
        if (configured <= 0) {
            return 12;
        }
        return Math.min(32, configured);
    }

    private static ThreadFactory scanThreadFactory() {
        AtomicInteger seq = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "wall-audit-scan-" + seq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static ThreadFactory deleteThreadFactory() {
        AtomicInteger seq = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "wall-audit-delete-" + seq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private void autoResumeDailyLimits() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        for (WallAuditJobEntity job : jobRepository.findByStatusInOrderByCreatedAtAsc(List.of("paused_daily_limit"))) {
            if (job.getDailyCounterDate() == null || job.getDailyCounterDate().isBefore(today)) {
                job.setCommunitiesCheckedToday(0);
                job.setDailyCounterDate(today);
                job.setStatus("queued");
                job.setErrorCode(null);
                job.setErrorMessage(null);
                job.setUpdatedAt(Instant.now());
                jobRepository.save(job);
            }
        }
    }

    void autoResumeDisconnected() {
        for (WallAuditJobEntity job : jobRepository.findByStatusInOrderByCreatedAtAsc(List.of("paused"))) {
            if (!isDisconnectPause(job)) {
                continue;
            }
            if (job.getCursorChannelIndex() >= job.scanChannelIds().size()) {
                continue;
            }
            UUID channelId = UUID.fromString(job.scanChannelIds().get(job.getCursorChannelIndex()));
            ChannelEntity channel =
                    channelRepository.findByIdAndDeletedAtIsNull(channelId).orElse(null);
            if (channel == null) {
                job.setStatus("queued");
                job.setErrorCode(null);
                job.setErrorMessage(null);
                job.setUpdatedAt(Instant.now());
                jobRepository.save(job);
                continue;
            }
            try {
                tokens.requireChannelToken(channel);
                job.setStatus("queued");
                job.setPauseRequested(false);
                job.setErrorCode(null);
                job.setErrorMessage(null);
                job.setUpdatedAt(Instant.now());
                jobRepository.save(job);
            } catch (RuntimeException ex) {
                log.debug("Wall audit still waiting for VK reconnect job={}: {}", job.getId(), ex.getMessage());
            }
        }
    }

    boolean processDeletes(boolean parallel) {
        LinkedHashSet<UUID> workspaceIds = new LinkedHashSet<>();
        addWorkspaceIds(workspaceIds, findingRepository.findDistinctWorkspaceIdsByStatus("delete_queued"));
        addWorkspaceIds(workspaceIds, findingRepository.findDistinctWorkspaceIdsByStatus("deleting"));
        if (workspaceIds.isEmpty()) {
            clearDeleteFlags();
            return false;
        }
        dispatchDeletes(new ArrayList<>(workspaceIds), parallel);
        return true;
    }

    private static void addWorkspaceIds(Set<UUID> target, List<UUID> source) {
        if (source == null) {
            return;
        }
        for (UUID workspaceId : source) {
            if (workspaceId != null) {
                target.add(workspaceId);
            }
        }
    }

    void dispatchDeletes(List<UUID> workspaceIds, boolean parallel) {
        List<UUID> ready = new ArrayList<>();
        for (UUID workspaceId : workspaceIds) {
            if (workspaceId != null && !inFlightDeletes.contains(workspaceId)) {
                ready.add(workspaceId);
            }
        }
        if (ready.isEmpty()) {
            return;
        }
        if (!parallel || ready.size() == 1) {
            for (UUID workspaceId : ready) {
                runWorkspaceDelete(workspaceId);
            }
            return;
        }
        List<Future<?>> futures = new ArrayList<>();
        for (UUID workspaceId : ready) {
            futures.add(deletePool.submit(() -> runWorkspaceDelete(workspaceId)));
        }
        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                failInterruptedDeletes(ready);
                return;
            } catch (Exception ex) {
                log.warn("Wall audit parallel delete failed: {}", ex.getMessage());
            }
        }
    }

    private void runWorkspaceDelete(UUID workspaceId) {
        if (!inFlightDeletes.add(workspaceId)) {
            return;
        }
        try {
            processWorkspaceDelete(workspaceId);
        } catch (RuntimeException ex) {
            log.warn("Wall audit delete failed workspace={}: {}", workspaceId, ex.getMessage());
            failRemainingQueued(
                    workspaceId,
                    null,
                    humanDeleteReason(null, ex.getMessage() == null ? "ошибка VK" : ex.getMessage()));
        } finally {
            inFlightDeletes.remove(workspaceId);
        }
    }

    private void processWorkspaceDelete(UUID workspaceId) {
        Optional<WallAuditFindingEntity> queued =
                findingRepository.findFirstByWorkspaceIdAndStatusOrderByUpdatedAtAsc(workspaceId, "delete_queued");
        if (queued.isEmpty()) {
            queued = findingRepository.findFirstByWorkspaceIdAndStatusOrderByUpdatedAtAsc(workspaceId, "deleting");
        }
        if (queued.isEmpty()) {
            return;
        }
        WallAuditFindingEntity finding = reloadFinding(queued.get());
        if (!isQueuedDelete(finding.getStatus())) {
            return;
        }
        paceDeletes(workspaceId);
        finding = reloadFinding(finding);
        if (!isQueuedDelete(finding.getStatus())) {
            return;
        }
        try {
            ChannelEntity channel = finding.getChannelId() == null
                    ? null
                    : channelRepository
                            .findByIdAndDeletedAtIsNull(finding.getChannelId())
                            .orElse(null);
            VkToolsTokenResolver.Token token = channel != null
                    ? tokens.requireChannelToken(channel)
                    : tokens.requireWorkspaceToken(finding.getWorkspaceId());
            deleteOnVkWithRetry(finding, channel, token);
            markDeleted(finding);
        } catch (VkToolsVkException ex) {
            lastDeleteAtByWorkspace.put(workspaceId, System.currentTimeMillis());
            if (ex.floodControl() || ex.rateLimitReached()) {
                stopBatchForRateLimit(finding, ex);
                return;
            }
            if (ex.captchaNeeded() || ex.connectionLost()) {
                abortWorkspaceDeletes(
                        finding, ex.getErrorCode(), humanDeleteReason(ex.getErrorCode(), abortDeleteReason(ex)));
                pauseJobsForDelete(finding.getWorkspaceId(), ex);
                return;
            }
            failDelete(finding, ex.getErrorCode(), humanDeleteReason(ex.getErrorCode(), ex.getMessage()));
        } catch (ApiException ex) {
            lastDeleteAtByWorkspace.put(workspaceId, System.currentTimeMillis());
            if (ProblemCodes.CHANNEL_REAUTH_REQUIRED.equals(ex.getCode())) {
                abortWorkspaceDeletes(finding, null, humanDeleteReason(null, ex.getMessage()));
                pauseJobsForToken(finding.getWorkspaceId(), ex.getMessage());
                return;
            }
            failDelete(finding, null, humanDeleteReason(null, ex.getMessage()));
        } catch (RuntimeException ex) {
            lastDeleteAtByWorkspace.put(workspaceId, System.currentTimeMillis());
            failDelete(finding, null, humanDeleteReason(null, ex.getMessage()));
        }
    }

    private WallAuditFindingEntity refreshQueued(WallAuditFindingEntity finding) {
        if (finding == null) {
            return null;
        }
        WallAuditFindingEntity current = reloadFinding(finding);
        return isQueuedDelete(current.getStatus()) ? current : null;
    }

    private static String abortDeleteReason(VkToolsVkException ex) {
        if (ex.captchaNeeded()) {
            return "VK запросил капчу. Удаление остановлено.";
        }
        if (ex.connectionLost()) {
            return "Связь с VK прервалась. Повторите удаление после восстановления подключения.";
        }
        return ex.getMessage();
    }

    private void abortWorkspaceDeletes(WallAuditFindingEntity current, Integer errorCode, String reason) {
        failDelete(current, errorCode, reason);
        failRemainingQueued(current.getWorkspaceId(), errorCode, reason);
    }

    private void failRemainingQueued(UUID workspaceId, Integer errorCode, String reason) {
        for (String status : List.of("delete_queued", "deleting")) {
            for (WallAuditFindingEntity remaining : findingRepository.findByWorkspaceIdAndStatus(workspaceId, status)) {
                failQueued(remaining, errorCode, reason);
            }
        }
    }

    private void failInterruptedDeletes(List<UUID> workspaceIds) {
        for (UUID workspaceId : workspaceIds) {
            failRemainingQueued(workspaceId, null, "Удаление прервано");
        }
    }

    private void deleteOnVkWithRetry(
            WallAuditFindingEntity finding, ChannelEntity channel, VkToolsTokenResolver.Token token) {
        int retries = 0;
        while (true) {
            try {
                deleteOnVk(finding, channel, token);
                lastDeleteAtByWorkspace.put(finding.getWorkspaceId(), System.currentTimeMillis());
                return;
            } catch (VkToolsVkException ex) {
                lastDeleteAtByWorkspace.put(finding.getWorkspaceId(), System.currentTimeMillis());
                if (ex.tooManyRequests() && retries < TOO_MANY_REQUESTS_RETRIES) {
                    retries++;
                    sleeper.accept(DELETE_PACE_MS * retries);
                    continue;
                }
                throw ex;
            }
        }
    }

    private void paceDeletes(UUID workspaceId) {
        Long lastDeleteAt = lastDeleteAtByWorkspace.get(workspaceId);
        if (lastDeleteAt == null || lastDeleteAt <= 0) {
            return;
        }
        long wait = DELETE_PACE_MS - (System.currentTimeMillis() - lastDeleteAt);
        if (wait > 0) {
            sleeper.accept(wait);
        }
    }

    private WallAuditFindingEntity reloadFinding(WallAuditFindingEntity finding) {
        if (finding.getId() == null) {
            return finding;
        }
        return findingRepository.findById(finding.getId()).orElse(finding);
    }

    private static boolean isQueuedDelete(String status) {
        return "delete_queued".equals(status) || "deleting".equals(status);
    }

    private void markDeleted(WallAuditFindingEntity finding) {
        WallAuditFindingEntity current = refreshQueued(finding);
        if (current == null) {
            return;
        }
        current.setStatus("deleted");
        current.setDeleteErrorCode(null);
        current.setDeleteErrorMessage(null);
        current.setUpdatedAt(Instant.now());
        findingRepository.save(current);
        finding.setStatus("deleted");
        finding.setDeleteErrorCode(null);
        finding.setDeleteErrorMessage(null);
    }

    private void stopBatchForRateLimit(WallAuditFindingEntity current, VkToolsVkException ex) {
        String reason = humanDeleteReason(ex.getErrorCode(), RATE_LIMIT_REASON);
        failDelete(current, ex.getErrorCode(), reason);
        failRemainingQueued(current.getWorkspaceId(), ex.getErrorCode(), reason);
        recordDeleteFailure(current.getWorkspaceId(), vkDeleteError(reason));
    }

    private void failQueued(WallAuditFindingEntity finding, Integer errorCode, String reason) {
        WallAuditFindingEntity current = refreshQueued(finding);
        if (current == null) {
            return;
        }
        current.setStatus("delete_failed");
        current.setDeleteErrorCode(errorCode);
        current.setDeleteErrorMessage(reason);
        current.setUpdatedAt(Instant.now());
        findingRepository.save(current);
        finding.setStatus("delete_failed");
        finding.setDeleteErrorCode(errorCode);
        finding.setDeleteErrorMessage(reason);
    }

    private void deleteOnVk(WallAuditFindingEntity finding, ChannelEntity channel, VkToolsTokenResolver.Token token) {
        String ownerId = Long.toString(communityOwnerId(finding, channel));
        String postId = Long.toString(finding.getPostId());
        try {
            requireDeleted(vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "wall.delete",
                    Map.of("owner_id", ownerId, "post_id", postId)));
        } catch (VkToolsVkException ex) {
            if (!accessDenied(ex) || channel == null) {
                throw ex;
            }
            VkToolsTokenResolver.Token community = tokens.communityToken(channel);
            if (community == null
                    || community.accessToken() == null
                    || community.accessToken().equals(token.accessToken())) {
                throw ex;
            }
            requireDeleted(vk.call(
                    community.accessToken(),
                    community.rateKey(),
                    "wall.delete",
                    Map.of("owner_id", ownerId, "post_id", postId)));
        }
    }

    static long communityOwnerId(WallAuditFindingEntity finding, ChannelEntity channel) {
        long ownerId = finding.getOwnerId();
        if (ownerId == 0 && channel != null) {
            ownerId = Long.parseLong(ownerId(channel));
        }
        if (ownerId > 0) {
            return -ownerId;
        }
        return ownerId;
    }

    static void requireDeleted(JsonNode response) {
        if (response != null && response.asInt(0) == 1) {
            return;
        }
        throw new VkToolsVkException(1, "wall.delete", "VK не подтвердил удаление поста");
    }

    static boolean accessDenied(VkToolsVkException ex) {
        Integer code = ex.getErrorCode();
        return code != null && (code == 15 || code == 210);
    }

    private void failDelete(WallAuditFindingEntity finding, Integer errorCode, String reason) {
        WallAuditFindingEntity current = refreshQueued(finding);
        if (current == null) {
            return;
        }
        log.warn("Wall audit delete failed finding={}: {}", current.getId(), reason);
        current.setStatus("delete_failed");
        current.setDeleteErrorCode(errorCode);
        current.setDeleteErrorMessage(reason);
        current.setUpdatedAt(Instant.now());
        findingRepository.save(current);
        finding.setStatus("delete_failed");
        finding.setDeleteErrorCode(errorCode);
        finding.setDeleteErrorMessage(reason);
        finding.setUpdatedAt(current.getUpdatedAt());
        recordDeleteFailure(current.getWorkspaceId(), vkDeleteError(reason));
    }

    private void recordDeleteFailure(UUID workspaceId, String message) {
        jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .findFirst()
                .ifPresent(job -> {
                    job.setErrorCode("wall_delete_failed");
                    job.setErrorMessage(message);
                    job.setUpdatedAt(Instant.now());
                    jobRepository.save(job);
                });
    }

    static String vkDeleteError(VkToolsVkException ex) {
        return vkDeleteError(humanDeleteReason(ex.getErrorCode(), ex.getMessage()));
    }

    static String vkDeleteError(String detail) {
        String suffix = detail == null || detail.isBlank() ? "ошибка VK" : detail.trim();
        return "Не удалось удалить пост во ВКонтакте: " + suffix;
    }

    static String humanDeleteReason(Integer code, String detail) {
        if (code != null) {
            return switch (code) {
                case 6 -> "VK ограничил частоту запросов";
                case 9 -> "Сработал flood-контроль VK";
                case 29 -> "Достигнут лимит запросов VK";
                case 15, 210 -> "Недостаточно прав для удаления поста";
                case 100, 104 -> "Пост не найден во ВКонтакте";
                case 5, 27, 28 -> "Нет доступа к VK. Проверьте подключение";
                default -> detail == null || detail.isBlank() ? "ошибка VK" : detail.trim();
            };
        }
        return detail == null || detail.isBlank() ? "ошибка VK" : detail.trim();
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void pauseJobsForDelete(UUID workspaceId, VkToolsVkException ex) {
        for (WallAuditJobEntity job : jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)) {
            if (!job.isDeleteRequested() && !WallAuditService.OPEN_STATUSES.contains(job.getStatus())) {
                continue;
            }
            if (ex.captchaNeeded()) {
                job.setStatus(
                        job.getStatus().startsWith("paused")
                                        || "running".equals(job.getStatus())
                                        || "queued".equals(job.getStatus())
                                ? "paused_captcha"
                                : job.getStatus());
                job.setErrorCode("vk_captcha_needed");
                job.setErrorMessage("VK запросил капчу. Удаление остановлено, найденные посты сохранены.");
            } else if (ex.connectionLost()) {
                job.setStatus(
                        job.getStatus().startsWith("paused")
                                        || "running".equals(job.getStatus())
                                        || "queued".equals(job.getStatus())
                                ? "paused"
                                : job.getStatus());
                job.setErrorCode(ex.getErrorCode() == null ? VK_NETWORK : VK_DISCONNECTED);
                job.setErrorMessage("Связь с VK прервалась. Удаление продолжится после восстановления подключения.");
            } else {
                job.setStatus(
                        job.getStatus().startsWith("paused")
                                        || "running".equals(job.getStatus())
                                        || "queued".equals(job.getStatus())
                                ? "paused_rate_limit"
                                : job.getStatus());
                job.setErrorCode("rate_limited");
                job.setErrorMessage("VK ограничил частоту запросов. Удаление приостановлено.");
            }
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
            break;
        }
    }

    private void pauseJobsForToken(UUID workspaceId, String message) {
        for (WallAuditJobEntity job : jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)) {
            if (!job.isDeleteRequested() && !WallAuditService.OPEN_STATUSES.contains(job.getStatus())) {
                continue;
            }
            job.setStatus(
                    job.getStatus().startsWith("paused")
                                    || "running".equals(job.getStatus())
                                    || "queued".equals(job.getStatus())
                            ? "paused"
                            : job.getStatus());
            job.setErrorCode(ProblemCodes.CHANNEL_REAUTH_REQUIRED);
            job.setErrorMessage(message);
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
            break;
        }
    }

    private void clearDeleteFlags() {
        for (WallAuditJobEntity job : jobRepository.findByDeleteRequestedTrueAndStatusIn(List.of(
                "queued",
                "running",
                "paused",
                "paused_rate_limit",
                "paused_captcha",
                "paused_daily_limit",
                "succeeded",
                "failed",
                "cancelled"))) {
            job.setDeleteRequested(false);
            job.setDeleteFindingIds(List.of());
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
        }
    }

    void processScan(UUID jobId) {
        WallAuditJobEntity job = jobRepository.findById(jobId).orElse(null);
        if (job == null) {
            return;
        }
        if (job.isCancelRequested()) {
            finish(job, "cancelled", null, "Обход остановлен");
            return;
        }
        if (job.isPauseRequested()) {
            job.setStatus("paused");
            job.setErrorMessage("Обход поставлен на паузу");
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
            return;
        }
        resetDailyCounter(job);
        skipAlreadyChecked(job);
        if (job.getCommunitiesCheckedToday() >= job.getDailyLimit()
                && job.getCursorWallOffset() == 0
                && job.getCursorChannelIndex() < job.scanChannelIds().size()) {
            pauseDaily(job);
            return;
        }
        if (job.getCursorChannelIndex() >= job.scanChannelIds().size()) {
            finish(job, "succeeded", null, null);
            return;
        }
        job.setStatus("running");
        job.setStartedAt(job.getStartedAt() == null ? Instant.now() : job.getStartedAt());
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);

        UUID channelId = UUID.fromString(job.scanChannelIds().get(job.getCursorChannelIndex()));
        ChannelEntity channel =
                channelRepository.findByIdAndDeletedAtIsNull(channelId).orElse(null);
        if (channel == null) {
            completeCommunity(job);
            return;
        }
        try {
            VkToolsTokenResolver.Token token = tokens.requireChannelToken(channel);
            scanPage(job, channel, token);
        } catch (VkToolsVkException ex) {
            if (ex.captchaNeeded()) {
                pause(
                        job,
                        "paused_captcha",
                        "vk_captcha_needed",
                        "VK запросил капчу. Обход остановлен, прогресс сохранён.");
                return;
            }
            if (ex.shouldStopJob()) {
                pause(job, "paused_rate_limit", "rate_limited", "VK ограничил частоту запросов. Обход приостановлен.");
                return;
            }
            if (ex.connectionLost()) {
                pause(
                        job,
                        "paused",
                        ex.getErrorCode() == null ? VK_NETWORK : VK_DISCONNECTED,
                        "Связь с VK прервалась. Обход продолжится с того же сообщества после восстановления.");
                return;
            }
            log.warn("Wall audit scan failed job={} channel={}: {}", jobId, channelId, ex.getMessage());
            completeCommunity(job);
        } catch (ApiException ex) {
            if (ProblemCodes.CHANNEL_REAUTH_REQUIRED.equals(ex.getCode())) {
                pause(job, "paused", ProblemCodes.CHANNEL_REAUTH_REQUIRED, ex.getMessage());
                return;
            }
            log.warn("Wall audit scan failed job={}: {}", jobId, ex.getMessage());
            pause(job, "paused", "wall_audit_failed", ex.getMessage());
        } catch (RuntimeException ex) {
            log.warn("Wall audit scan failed job={}: {}", jobId, ex.getMessage());
            pause(job, "paused", VK_NETWORK, "Сеть VK недоступна. Обход продолжится с того же сообщества.");
        }
    }

    private void scanPage(WallAuditJobEntity job, ChannelEntity channel, VkToolsTokenResolver.Token token) {
        String owner = ownerId(channel);
        JsonNode response = vk.call(
                token.accessToken(),
                token.rateKey(),
                "wall.get",
                Map.of(
                        "owner_id",
                        owner,
                        "offset",
                        Integer.toString(job.getCursorWallOffset()),
                        "count",
                        Integer.toString(PAGE_SIZE)));
        JsonNode items = response == null ? null : (response.isArray() ? response : response.path("items"));
        Instant cutoff = cutoff(job);
        Instant endExclusive = endExclusive(job);
        boolean reachedOld = items == null || !items.isArray() || items.isEmpty();
        boolean wallEnded = items == null || !items.isArray() || items.size() < PAGE_SIZE;
        int seen = 0;
        LocalDate oldestInRange = null;
        if (items != null && items.isArray()) {
            for (JsonNode post : items) {
                seen++;
                Instant posted = Instant.ofEpochSecond(post.path("date").asLong(0));
                boolean pinned = post.path("is_pinned").asInt(0) == 1;
                if (!posted.isBefore(endExclusive)) {
                    continue;
                }
                if (posted.isBefore(cutoff)) {
                    if (pinned) {
                        continue;
                    }
                    reachedOld = true;
                    break;
                }
                LocalDate postedDate = posted.atZone(ZoneOffset.UTC).toLocalDate();
                if (oldestInRange == null || postedDate.isBefore(oldestInRange)) {
                    oldestInRange = postedDate;
                }
                saveFinding(job, channel, owner, post, posted);
            }
        }
        if (oldestInRange != null) {
            updateProgress(job, channel.getId(), oldestInRange, false);
        }
        if (reachedOld || seen < PAGE_SIZE) {
            completeCommunity(job, reachedOld, wallEnded || seen < PAGE_SIZE);
            return;
        }
        job.setCursorWallOffset(job.getCursorWallOffset() + PAGE_SIZE);
        job.setFindingsCount((int) findingRepository.countByWorkspaceIdAndStatus(job.getWorkspaceId(), "pending")
                + (int) findingRepository.countByWorkspaceIdAndStatus(job.getWorkspaceId(), "hidden")
                + (int) findingRepository.countByWorkspaceIdAndStatus(job.getWorkspaceId(), "deleted")
                + (int) findingRepository.countByWorkspaceIdAndStatus(job.getWorkspaceId(), "delete_queued"));
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
    }

    static Instant cutoff(WallAuditJobEntity job) {
        LocalDate from = job.getPostedFrom();
        if (from == null) {
            from = LocalDate.now(ZoneOffset.UTC).minusYears(1);
        }
        return from.atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    static Instant endExclusive(WallAuditJobEntity job) {
        LocalDate to = job.getPostedTo();
        if (to == null) {
            return Instant.parse("9999-12-31T00:00:00Z");
        }
        return to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    private void saveFinding(
            WallAuditJobEntity job, ChannelEntity channel, String owner, JsonNode post, Instant posted) {
        WallAuditMatcher.Match match = WallAuditMatcher.match(post, job.getTriggerWords(), job.isSearchAds());
        if (!match.found()) {
            return;
        }
        if (match.triggerWord() == null && !(job.isSearchAds() && match.ad())) {
            return;
        }
        long ownerId = post.path("owner_id").asLong(Long.parseLong(owner));
        if (ownerId == 0) {
            ownerId = Long.parseLong(owner);
        } else if (ownerId > 0) {
            ownerId = -ownerId;
        }
        long postId = post.path("id").asLong();
        if (findingRepository
                .findByWorkspaceIdAndOwnerIdAndPostId(job.getWorkspaceId(), ownerId, postId)
                .isPresent()) {
            return;
        }
        WallAuditFindingEntity finding = new WallAuditFindingEntity();
        finding.setWorkspaceId(job.getWorkspaceId());
        finding.setJobId(job.getId());
        finding.setChannelId(channel.getId());
        finding.setCommunityExternalId(channel.getExternalId());
        finding.setCommunityTitle(channel.getTitle());
        finding.setCommunityUrl(communityUrl(channel));
        finding.setOwnerId(ownerId);
        finding.setPostId(postId);
        finding.setPostUrl("https://vk.com/wall" + ownerId + "_" + postId);
        finding.setPostText(trim(post.path("text").asText("")));
        finding.setTriggerWord(match.triggerWord());
        finding.setAd(match.ad());
        finding.setErid(match.erid());
        finding.setPostedAt(posted);
        finding.setStatus("pending");
        finding.setCreatedAt(Instant.now());
        finding.setUpdatedAt(Instant.now());
        findingRepository.save(finding);
        job.setFindingsCount(job.getFindingsCount() + 1);
    }

    private void skipAlreadyChecked(WallAuditJobEntity job) {
        LinkedHashSet<String> checked = new LinkedHashSet<>(job.getCheckedChannelIds());
        List<String> scanIds = job.scanChannelIds();
        while (job.getCursorChannelIndex() < scanIds.size()) {
            String current = scanIds.get(job.getCursorChannelIndex());
            boolean skip = checked.contains(current);
            if (!skip) {
                WallAuditGroupProgressEntity progress = progressRepository
                        .findByWorkspaceIdAndChannelId(job.getWorkspaceId(), UUID.fromString(current))
                        .orElse(null);
                skip = WallAuditProgress.fullyChecked(progress, job.getPostedFrom())
                        && (job.getRunChannelIds() == null
                                || job.getRunChannelIds().isEmpty());
            }
            if (!skip) {
                break;
            }
            if (checked.add(current) && !job.getCheckedChannelIds().contains(current)) {
                job.setCommunitiesChecked(job.getCommunitiesChecked() + 1);
            }
            job.setCursorChannelIndex(job.getCursorChannelIndex() + 1);
            job.setCursorWallOffset(0);
        }
        job.setCheckedChannelIds(new ArrayList<>(checked));
    }

    private void completeCommunity(WallAuditJobEntity job) {
        completeCommunity(job, true, false);
    }

    private void completeCommunity(WallAuditJobEntity job, boolean reachedStart, boolean wallEnded) {
        String current = job.scanChannelIds().get(job.getCursorChannelIndex());
        UUID channelId = UUID.fromString(current);
        LocalDate checkedUntil = reachedStart && job.getPostedFrom() != null
                ? job.getPostedFrom()
                : progressRepository
                        .findByWorkspaceIdAndChannelId(job.getWorkspaceId(), channelId)
                        .map(WallAuditGroupProgressEntity::getCheckedUntil)
                        .orElse(job.getPostedFrom());
        updateProgress(job, channelId, checkedUntil, wallEnded && !reachedStart);
        LinkedHashSet<String> checked = new LinkedHashSet<>(job.getCheckedChannelIds());
        if (checked.add(current)) {
            job.setCommunitiesChecked(job.getCommunitiesChecked() + 1);
            job.setCommunitiesCheckedToday(job.getCommunitiesCheckedToday() + 1);
        }
        job.setCheckedChannelIds(new ArrayList<>(checked));
        job.setCursorChannelIndex(job.getCursorChannelIndex() + 1);
        job.setCursorWallOffset(0);
        job.setUpdatedAt(Instant.now());
        skipAlreadyChecked(job);
        if (job.getCursorChannelIndex() >= job.scanChannelIds().size()) {
            finish(job, "succeeded", null, null);
            return;
        }
        if (job.getCommunitiesCheckedToday() >= job.getDailyLimit()) {
            pauseDaily(job);
            return;
        }
        jobRepository.save(job);
    }

    private void updateProgress(WallAuditJobEntity job, UUID channelId, LocalDate checkedUntil, boolean wallComplete) {
        WallAuditGroupProgressEntity progress = progressRepository
                .findByWorkspaceIdAndChannelId(job.getWorkspaceId(), channelId)
                .orElseGet(WallAuditGroupProgressEntity::new);
        progress.setWorkspaceId(job.getWorkspaceId());
        progress.setChannelId(channelId);
        if (checkedUntil != null
                && (progress.getCheckedUntil() == null || checkedUntil.isBefore(progress.getCheckedUntil()))) {
            progress.setCheckedUntil(checkedUntil);
        } else if (progress.getCheckedUntil() == null) {
            progress.setCheckedUntil(checkedUntil);
        }
        if (wallComplete) {
            progress.setWallComplete(true);
        }
        progress.setUpdatedAt(Instant.now());
        progressRepository.save(progress);
    }

    private void resetDailyCounter(WallAuditJobEntity job) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (job.getDailyCounterDate() == null || job.getDailyCounterDate().isBefore(today)) {
            job.setDailyCounterDate(today);
            job.setCommunitiesCheckedToday(0);
        }
    }

    private void pauseDaily(WallAuditJobEntity job) {
        pause(
                job,
                "paused_daily_limit",
                "daily_limit",
                "Достигнут дневной лимит обхода. Продолжим на следующий день или после возобновления.");
    }

    private void pause(WallAuditJobEntity job, String status, String code, String message) {
        job.setStatus(status);
        job.setErrorCode(code);
        job.setErrorMessage(message);
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
    }

    private void finish(WallAuditJobEntity job, String status, String code, String message) {
        job.setStatus(status);
        job.setErrorCode(code);
        job.setErrorMessage(message);
        job.setFinishedAt(Instant.now());
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
    }

    static boolean isDisconnectPause(WallAuditJobEntity job) {
        String code = job.getErrorCode();
        return VK_DISCONNECTED.equals(code)
                || VK_NETWORK.equals(code)
                || ProblemCodes.CHANNEL_REAUTH_REQUIRED.equals(code);
    }

    static String ownerId(ChannelEntity channel) {
        String external = channel.getExternalId() == null ? "" : channel.getExternalId();
        if (external.startsWith("-")) {
            return external;
        }
        return "-" + external;
    }

    static String communityUrl(ChannelEntity channel) {
        String screen = channel.getUsername();
        if (screen != null && !screen.isBlank()) {
            return "https://vk.com/" + screen.replace("@", "");
        }
        String id =
                channel.getExternalId() == null ? "" : channel.getExternalId().replace("-", "");
        if ("page".equals(channel.getType())) {
            return "https://vk.com/public" + id;
        }
        return "https://vk.com/club" + id;
    }

    private static String trim(String text) {
        if (text == null) {
            return "";
        }
        String compact = text.replace('\n', ' ').trim();
        return compact.length() > 240 ? compact.substring(0, 240) : compact;
    }
}
