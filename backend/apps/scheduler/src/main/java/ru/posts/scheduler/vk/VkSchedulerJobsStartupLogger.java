package ru.posts.scheduler.vk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Logs one INFO line per VK scheduler job at startup, including jobs that are disabled, so a deploy can
 * be verified from logs. The per-job {@code vk.scheduler.job.enabled} lines are written by the jobs
 * themselves; this component adds {@code vk.scheduler.job.disabled} for jobs that were not registered.
 */
@Component
public class VkSchedulerJobsStartupLogger {

    private static final Logger log = LoggerFactory.getLogger(VkSchedulerJobsStartupLogger.class);

    private final ObjectProvider<VkTokenRefreshScheduler> tokenRefresh;
    private final ObjectProvider<VkNarrowedRefreshRetryScheduler> narrowedRetry;
    private final ObjectProvider<VkOverdueWaitingPermissionsScheduler> overdueCancel;

    public VkSchedulerJobsStartupLogger(
            ObjectProvider<VkTokenRefreshScheduler> tokenRefresh,
            ObjectProvider<VkNarrowedRefreshRetryScheduler> narrowedRetry,
            ObjectProvider<VkOverdueWaitingPermissionsScheduler> overdueCancel) {
        this.tokenRefresh = tokenRefresh;
        this.narrowedRetry = narrowedRetry;
        this.overdueCancel = overdueCancel;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logDisabledJobs() {
        logIfDisabled(tokenRefresh, "vk.token.refresh.background", "posts.vk.token-refresh-scheduler.enabled=false");
        logIfDisabled(
                narrowedRetry,
                "vk.token.refresh.narrowed_retry",
                "posts.vk.narrowed-refresh-retry-scheduler.enabled=false or VK ID refresher absent");
        logIfDisabled(
                overdueCancel,
                "vk.account.waiting_permissions.overdue_cancel",
                "posts.vk.overdue-waiting-permissions-cancel-enabled=false");
    }

    private static void logIfDisabled(ObjectProvider<?> job, String name, String reason) {
        if (job.getIfAvailable() == null) {
            log.info("vk.scheduler.job.disabled job={} reason={}", name, reason);
        }
    }
}
