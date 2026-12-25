package ru.posts.scheduler.ord;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.ord.reporting.impressions.OrdImpressionsSnapshotService;

/** Caches live impressions for active marked posts so deleted walls still have a view count. */
@Component
public class OrdImpressionsSnapshotScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrdImpressionsSnapshotScheduler.class);

    private final OrdImpressionsSnapshotService snapshotService;

    public OrdImpressionsSnapshotScheduler(OrdImpressionsSnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    @Scheduled(fixedDelayString = "${posts.ord.impressions.snapshot-interval-ms:21600000}")
    @SchedulerLock(name = "ordImpressionsSnapshot", lockAtMostFor = "50m", lockAtLeastFor = "1m")
    public void snapshotActiveMarkedPosts() {
        int updated = snapshotService.snapshotActiveMarkedPosts();
        if (updated > 0) {
            log.info("ORD impressions snapshot job updated {} creatives", updated);
        }
    }
}
