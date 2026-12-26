package ru.posts.api.tools;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkToolJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkToolJobRepository;

/** Claims queued VK tool jobs and runs them with the shared rate limiter. */
@Component
@Profile("!openapi")
public class VkToolsJobWorker {

    private static final Logger log = LoggerFactory.getLogger(VkToolsJobWorker.class);

    private final VkToolJobRepository jobRepository;
    private final ChannelRepository channelRepository;
    private final VkToolsTokenResolver tokens;
    private final VkToolsServiceImpl service;
    private final VkToolsProperties properties;
    private final AtomicBoolean recovered = new AtomicBoolean();

    public VkToolsJobWorker(
            VkToolJobRepository jobRepository,
            ChannelRepository channelRepository,
            VkToolsTokenResolver tokens,
            VkToolsServiceImpl service,
            VkToolsProperties properties) {
        this.jobRepository = jobRepository;
        this.channelRepository = channelRepository;
        this.tokens = tokens;
        this.service = service;
        this.properties = properties;
    }

    @Scheduled(fixedDelay = 1000)
    public void tick() {
        if (!properties.isWorkerEnabled()) {
            return;
        }
        processOnce();
    }

    public void processOnce() {
        if (recovered.compareAndSet(false, true)) {
            recoverInterrupted();
        }
        List<VkToolJobEntity> queued = jobRepository.findByStatusInOrderByCreatedAtAsc(List.of("queued"));
        if (queued.isEmpty()) {
            return;
        }
        run(queued.get(0).getId());
    }

    @Transactional
    void recoverInterrupted() {
        for (VkToolJobEntity job : jobRepository.findByStatusInOrderByCreatedAtAsc(List.of("running"))) {
            job.setStatus("queued");
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);
        }
    }

    void run(java.util.UUID jobId) {
        VkToolJobEntity job = jobRepository.findById(jobId).orElse(null);
        if (job == null || !"queued".equals(job.getStatus())) {
            return;
        }
        job.setStatus("running");
        job.setStartedAt(job.getStartedAt() == null ? Instant.now() : job.getStartedAt());
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
        try {
            ChannelEntity channel = channelRepository
                    .findByIdAndDeletedAtIsNull(job.getChannelId())
                    .orElseThrow(() -> new IllegalStateException("Канал задачи не найден"));
            VkToolsTokenResolver.Token token = tokens.requireChannelToken(channel);
            int processed = job.getProcessedCount();
            int deleted = job.getDeletedCount();
            int failed = job.getFailedCount();
            Set<String> processedIds =
                    new LinkedHashSet<>(job.getProcessedIds() == null ? List.of() : job.getProcessedIds());
            List<VkToolsServiceImpl.ScanItem> items;
            try {
                items = service.scanForJob(job, channel, token);
            } catch (VkToolsVkException ex) {
                if (pauseIfNeeded(job, processed, deleted, failed, ex)) {
                    return;
                }
                throw ex;
            }
            List<VkToolsServiceImpl.ScanItem> remaining = remainingItems(items, processedIds);
            if (job.getMatchedCount() <= 0) {
                job.setMatchedCount(processed + remaining.size());
            } else if (processed + remaining.size() > job.getMatchedCount()) {
                job.setMatchedCount(processed + remaining.size());
            }
            jobRepository.save(job);
            for (VkToolsServiceImpl.ScanItem item : remaining) {
                job = jobRepository.findById(jobId).orElse(job);
                if (job.isCancelRequested()) {
                    finish(job, "cancelled", null, "Задача отменена");
                    return;
                }
                try {
                    service.deleteItem(job.getTool(), token, item);
                    deleted++;
                } catch (VkToolsVkException ex) {
                    if (pauseIfNeeded(job, processed, deleted, failed, ex)) {
                        return;
                    }
                    failed++;
                    log.warn("VK tools delete failed job={} item={}: {}", jobId, item.id(), ex.getMessage());
                }
                processed++;
                processedIds.add(item.id());
                job.setProcessedCount(processed);
                job.setDeletedCount(deleted);
                job.setFailedCount(failed);
                job.setProcessedIds(new ArrayList<>(processedIds));
                job.setUpdatedAt(Instant.now());
                jobRepository.save(job);
            }
            finish(job, "succeeded", null, null);
        } catch (RuntimeException ex) {
            log.warn("VK tools job {} failed: {}", jobId, ex.getMessage());
            VkToolJobEntity failed = jobRepository.findById(jobId).orElse(job);
            finish(failed, "failed", "vk_tools_failed", ex.getMessage());
        }
    }

    static List<VkToolsServiceImpl.ScanItem> remainingItems(
            List<VkToolsServiceImpl.ScanItem> items, Set<String> processedIds) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        if (processedIds == null || processedIds.isEmpty()) {
            return items;
        }
        List<VkToolsServiceImpl.ScanItem> remaining = new ArrayList<>();
        for (VkToolsServiceImpl.ScanItem item : items) {
            if (!processedIds.contains(item.id())) {
                remaining.add(item);
            }
        }
        return remaining;
    }

    private boolean pauseIfNeeded(VkToolJobEntity job, int processed, int deleted, int failed, VkToolsVkException ex) {
        if (!ex.shouldStopJob()) {
            return false;
        }
        job.setProcessedCount(processed);
        job.setDeletedCount(deleted);
        job.setFailedCount(failed);
        int remaining = job.getMatchedCount() <= 0 ? 0 : Math.max(0, job.getMatchedCount() - processed);
        Integer nextOffset = nextOffset(job, processed);
        String message = VkToolsLimits.pauseMessage(ex, processed, remaining, nextOffset);
        if (job.getMatchedCount() <= 0) {
            message = message.replace("осталось: 0", "сканирование не завершено");
        }
        if (ex.captchaNeeded()) {
            finish(job, "paused_captcha", "vk_captcha_needed", message);
            return true;
        }
        if (ex.floodControl()) {
            finish(job, "paused_rate_limit", "vk_flood_control", message);
            return true;
        }
        if (ex.rateLimitReached()) {
            finish(job, "paused_rate_limit", "vk_rate_limit_reached", message);
            return true;
        }
        finish(job, "paused_rate_limit", "rate_limited", message);
        return true;
    }

    static Integer nextOffset(VkToolJobEntity job, int processed) {
        if (job == null || !"wall_delete".equals(job.getTool())) {
            return null;
        }
        Map<String, Object> filters = job.getFilters();
        if (filters != null && "links".equals(VkToolsFilters.text(filters, "source"))) {
            return null;
        }
        int offset = 0;
        Integer stored = filters == null ? null : VkToolsFilters.integer(filters, "offset");
        if (stored != null && stored > 0) {
            offset = stored;
        }
        return offset + Math.max(processed, 0);
    }

    private void finish(VkToolJobEntity job, String status, String errorCode, String errorMessage) {
        job.setStatus(status);
        job.setErrorCode(errorCode);
        job.setErrorMessage(errorMessage);
        job.setFinishedAt(status.startsWith("paused_") ? null : Instant.now());
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);
    }
}
