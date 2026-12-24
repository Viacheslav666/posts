package ru.posts.api.tools;

import java.time.Instant;
import java.util.List;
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
            List<VkToolsServiceImpl.ScanItem> items;
            try {
                items = service.scanForJob(job, channel, token);
            } catch (VkToolsVkException ex) {
                if (pauseIfNeeded(job, 0, 0, 0, ex)) {
                    return;
                }
                throw ex;
            }
            job.setMatchedCount(items.size());
            jobRepository.save(job);
            int processed = 0;
            int deleted = 0;
            int failed = 0;
            for (VkToolsServiceImpl.ScanItem item : items) {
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
                job.setProcessedCount(processed);
                job.setDeletedCount(deleted);
                job.setFailedCount(failed);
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

    private boolean pauseIfNeeded(VkToolJobEntity job, int processed, int deleted, int failed, VkToolsVkException ex) {
        if (ex.captchaNeeded()) {
            job.setProcessedCount(processed);
            job.setDeletedCount(deleted);
            job.setFailedCount(failed);
            finish(
                    job,
                    "paused_captcha",
                    "vk_captcha_needed",
                    "VK запросил капчу. Задача остановлена, чтобы не рисковать блокировкой аккаунта.");
            return true;
        }
        if (ex.tooManyRequests()) {
            job.setProcessedCount(processed);
            job.setDeletedCount(deleted);
            job.setFailedCount(failed);
            finish(job, "paused_rate_limit", "rate_limited", "VK ограничил частоту запросов. Задача приостановлена.");
            return true;
        }
        return false;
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
