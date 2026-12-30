package ru.posts.scheduler.vk;

import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;

/**
 * Standing rule: publications in {@code waiting_permissions} must not accumulate. Once a publication
 * is more than {@code posts.vk.overdue-waiting-permissions-threshold} (default 4 hours) past its
 * scheduled time, it is cancelled with {@code overdue_waiting_permissions_cancelled}.
 *
 * <p>Each account is processed in its own transaction, so a failure on one account never stops or
 * changes another account.
 */
@Component
@ConditionalOnProperty(
        name = "posts.vk.overdue-waiting-permissions-cancel-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class VkOverdueWaitingPermissionsScheduler {

    private static final Logger log = LoggerFactory.getLogger(VkOverdueWaitingPermissionsScheduler.class);

    private final VkAccountIncidentJdbc incidents;

    public VkOverdueWaitingPermissionsScheduler(VkAccountIncidentJdbc incidents) {
        this.incidents = incidents;
    }

    @Value("${posts.vk.overdue-waiting-permissions-cancel-interval-ms:300000}")
    private long intervalMs;

    /** One startup line per VK job so a deploy can confirm from logs that the job is registered. */
    @PostConstruct
    void logEnabled() {
        log.info(
                "vk.scheduler.job.enabled job=vk.account.waiting_permissions.overdue_cancel intervalMs={}", intervalMs);
    }

    @Scheduled(fixedDelayString = "${posts.vk.overdue-waiting-permissions-cancel-interval-ms:300000}")
    @SchedulerLock(name = "vkOverdueWaitingPermissionsCancel", lockAtMostFor = "4m", lockAtLeastFor = "10s")
    public void cancelExpired() {
        cancelExpired(Instant.now());
    }

    int cancelExpired(Instant now) {
        int total = 0;
        for (UUID accountId : incidents.accountsWithExpiredWaitingPermissions(now)) {
            try {
                int cancelled = incidents.cancelExpiredWaitingPermissions(accountId, now);
                if (cancelled > 0) {
                    total += cancelled;
                    log.info(
                            "vk.account.waiting_permissions.overdue_cancelled socialAccountId={} cancelled={} threshold={}",
                            accountId,
                            cancelled,
                            incidents.overdueWaitingPermissionsThreshold());
                }
            } catch (RuntimeException ex) {
                log.warn(
                        "vk.account.waiting_permissions.overdue_cancel_failed socialAccountId={} error={}",
                        accountId,
                        ex.toString());
            }
        }
        return total;
    }
}
