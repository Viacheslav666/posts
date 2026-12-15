package ru.posts.scheduler.dispatch;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.persistence.jdbc.RemotePostRegistryJdbc;

/** Deletes expired publish_intents so the table does not grow without bound. */
@Component
public class PublishIntentCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(PublishIntentCleanupJob.class);

    private final RemotePostRegistryJdbc registry;

    public PublishIntentCleanupJob(RemotePostRegistryJdbc registry) {
        this.registry = registry;
    }

    @Scheduled(fixedDelayString = "${posts.scheduler.intent-cleanup-ms:60000}")
    @SchedulerLock(name = "publishIntentCleanup", lockAtMostFor = "5m", lockAtLeastFor = "10s")
    public void cleanup() {
        int deleted = registry.deleteExpiredIntents();
        if (deleted > 0) {
            log.info("Deleted {} expired publish intents", deleted);
        }
    }
}
