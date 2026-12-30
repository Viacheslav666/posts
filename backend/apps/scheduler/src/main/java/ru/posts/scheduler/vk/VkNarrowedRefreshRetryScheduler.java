package ru.posts.scheduler.vk;

import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

/**
 * Retries VK ID token refreshes that returned narrowed scopes once {@code refresh_retry_after} is due.
 * Each account runs in its own {@code REQUIRES_NEW} transaction inside {@link VkIdUserTokenRefresher#ensureFresh(UUID)}
 * so a failure on one account never blocks retries for other accounts.
 */
public class VkNarrowedRefreshRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(VkNarrowedRefreshRetryScheduler.class);

    private final SocialAccountRepository accounts;
    private final VkIdUserTokenRefresher refresher;

    public VkNarrowedRefreshRetryScheduler(SocialAccountRepository accounts, VkIdUserTokenRefresher refresher) {
        this.accounts = accounts;
        this.refresher = refresher;
    }

    @Value("${posts.vk.narrowed-refresh-retry-interval-ms:30000}")
    private long intervalMs;

    /** One startup line per VK job so a deploy can confirm from logs that the job is registered. */
    @PostConstruct
    void logEnabled() {
        log.info("vk.scheduler.job.enabled job=vk.token.refresh.narrowed_retry intervalMs={}", intervalMs);
    }

    @Scheduled(fixedDelayString = "${posts.vk.narrowed-refresh-retry-interval-ms:30000}")
    @SchedulerLock(name = "vkNarrowedRefreshRetry", lockAtMostFor = "2m", lockAtLeastFor = "10s")
    public void retryDueAccounts() {
        retryDueAccounts(Instant.now());
    }

    int retryDueAccounts(Instant now) {
        Instant cutoff = now == null ? Instant.now() : now;
        List<UUID> due = accounts.findVkIdsDueForRefreshRetry(cutoff);
        int attempted = 0;
        for (UUID accountId : due) {
            try {
                refresher.ensureFresh(accountId);
                attempted++;
            } catch (RuntimeException ex) {
                log.warn(
                        "vk.token.refresh.narrowed_retry.failed socialAccountId={} reason={}",
                        accountId,
                        ex.getMessage());
            }
        }
        if (!due.isEmpty()) {
            log.info("vk.token.refresh.narrowed_retry due={} attempted={}", due.size(), attempted);
        }
        return attempted;
    }
}
