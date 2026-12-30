package ru.posts.scheduler.vk;

import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * Proactively refreshes VK ID user tokens so groups stay connected when nobody logs in for days.
 */
public class VkTokenRefreshScheduler {

    private static final Logger log = LoggerFactory.getLogger(VkTokenRefreshScheduler.class);

    private final SocialAccountRepository accounts;
    private final VkIdUserTokenRefresher refresher;

    public VkTokenRefreshScheduler(SocialAccountRepository accounts, VkIdUserTokenRefresher refresher) {
        this.accounts = accounts;
        this.refresher = refresher;
    }

    @Value("${posts.vk.token-refresh-interval-ms:900000}")
    private long intervalMs;

    /** One startup line per VK job so a deploy can confirm from logs that the job is registered. */
    @PostConstruct
    void logEnabled() {
        log.info("vk.scheduler.job.enabled job=vk.token.refresh.background intervalMs={}", intervalMs);
    }

    @Scheduled(fixedDelayString = "${posts.vk.token-refresh-interval-ms:900000}")
    @SchedulerLock(name = "vkTokenRefresh", lockAtMostFor = "14m", lockAtLeastFor = "30s")
    public void refreshDueTokens() {
        refreshDueTokens(Instant.now());
    }

    int refreshDueTokens(Instant now) {
        Instant horizon = (now == null ? Instant.now() : now).plus(15, ChronoUnit.MINUTES);
        List<UUID> due = accounts.findVkIdsDueForRefresh(horizon);
        int refreshed = 0;
        for (UUID accountId : due) {
            try {
                refresher.ensureFresh(accountId);
                refreshed++;
            } catch (RuntimeException ex) {
                log.warn("vk.token.refresh.background.failed socialAccountId={} reason={}", accountId, ex.getMessage());
            }
        }
        if (!due.isEmpty()) {
            log.info("vk.token.refresh.background due={} refreshed={}", due.size(), refreshed);
        }
        return refreshed;
    }
}
