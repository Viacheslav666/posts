package ru.posts.scheduler.cover;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.cover.CoverApplyService;

/** Picks due enabled covers, renders 1920x768 and uploads to VK with rate-limit backoff. */
@Component
@ConditionalOnBean(CoverApplyService.class)
public class CoverApplyScheduler {

    private static final Logger log = LoggerFactory.getLogger(CoverApplyScheduler.class);

    private final CoverApplyService applyService;

    public CoverApplyScheduler(CoverApplyService applyService) {
        this.applyService = applyService;
    }

    @Scheduled(fixedDelayString = "${posts.scheduler.cover-apply-interval-ms:15000}")
    @SchedulerLock(name = "coverApplyDue", lockAtMostFor = "2m", lockAtLeastFor = "5s")
    public void applyDue() {
        int processed = applyService.applyDue(5);
        if (processed > 0) {
            log.info("cover applyDue processed={}", processed);
        }
    }
}
