package ru.posts.scheduler.vk;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

/**
 * Periodic maintenance for the VK grabber safe queue:
 * <ol>
 *   <li>Cancels grabber reservations whose freshness TTL (default PT24H) has elapsed
 *       ({@code grabber_expired}) and schedules 24h soft-hide.
 *   <li>Flags {@code unknown_outcome} reservations stuck longer than {@code stuckThreshold}
 *       with a visible error code without resending.
 * </ol>
 *
 * <p>Registered via {@link VkSchedulerAutoConfiguration} (not {@code @ConditionalOnBean} on a
 * component-scanned bean; see #190).
 */
public class VkGrabberSafeQueueScheduler {

    private static final Logger log = LoggerFactory.getLogger(VkGrabberSafeQueueScheduler.class);

    private final VkGrabberQueueJdbc queueJdbc;
    private final Counter expiredCounter;
    private final Counter stuckUnknownCounter;

    @Value("${posts.vk.grabber-safe-queue-maintenance-interval-ms:300000}")
    private long intervalMs = 300_000L;

    @Value("${posts.vk.grabber-safe-queue-unknown-outcome-stuck-threshold:PT15M}")
    private String stuckThresholdIso = "PT15M";

    private Duration resolveStuckThreshold() {
        try {
            return Duration.parse(stuckThresholdIso);
        } catch (RuntimeException ignored) {
            return VkGrabberQueueConfig.DEFAULT_UNKNOWN_OUTCOME_STUCK_THRESHOLD;
        }
    }

    public VkGrabberSafeQueueScheduler(VkGrabberQueueJdbc queueJdbc, MeterRegistry meterRegistry) {
        this.queueJdbc = queueJdbc;
        this.expiredCounter = meterRegistry == null
                ? null
                : Counter.builder("posts.vk.grabber.safe_queue.expired").register(meterRegistry);
        this.stuckUnknownCounter = meterRegistry == null
                ? null
                : Counter.builder("posts.vk.grabber.safe_queue.unknown_outcome_stuck")
                        .register(meterRegistry);
    }

    /** Startup log line so deploys can verify the job is registered. */
    @PostConstruct
    void logEnabled() {
        log.info(
                "vk.scheduler.job.enabled job=vk.grabber.safe_queue.maintenance intervalMs={} stuckThreshold={}",
                intervalMs,
                resolveStuckThreshold());
    }

    @Scheduled(fixedDelayString = "${posts.vk.grabber-safe-queue-maintenance-interval-ms:300000}")
    @SchedulerLock(name = "vkGrabberSafeQueueMaintenance", lockAtMostFor = "4m", lockAtLeastFor = "10s")
    public void runMaintenance() {
        runMaintenance(Instant.now());
    }

    public MaintenanceResult runMaintenance(Instant now) {
        int expired = queueJdbc.expireStaleGrabberReservations(now);
        if (expired > 0) {
            if (expiredCounter != null) {
                expiredCounter.increment(expired);
            }
            log.info("vk.grabber.safe_queue.expired_sweep count={}", expired);
        }
        int stuck = queueJdbc.flagStuckUnknownOutcome(now, resolveStuckThreshold());
        if (stuck > 0) {
            if (stuckUnknownCounter != null) {
                stuckUnknownCounter.increment(stuck);
            }
            log.warn(
                    "vk.grabber.safe_queue.unknown_outcome_stuck count={} threshold={}",
                    stuck,
                    resolveStuckThreshold());
        }
        return new MaintenanceResult(expired, stuck);
    }

    public record MaintenanceResult(int expired, int stuckUnknownOutcome) {}
}
