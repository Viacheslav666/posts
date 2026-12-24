package ru.posts.scheduler.ord;

import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.ord.reporting.OrdMarkedPostAutodeleteService;

/** Periodic check: marked posts past the display period get a delete action. */
@Component
public class OrdMarkedPostAutodeleteScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrdMarkedPostAutodeleteScheduler.class);

    private final OrdMarkedPostAutodeleteService autodeleteService;

    public OrdMarkedPostAutodeleteScheduler(OrdMarkedPostAutodeleteService autodeleteService) {
        this.autodeleteService = autodeleteService;
    }

    @Scheduled(cron = "${posts.ord.autodelete.cron:0 20 * * * *}", zone = "Europe/Moscow")
    @SchedulerLock(name = "ordMarkedPostAutodelete", lockAtMostFor = "20m", lockAtLeastFor = "30s")
    public void enqueueDueDeletes() {
        int created = autodeleteService.enqueueDueDeletes(Instant.now());
        if (created > 0) {
            log.info("ORD autodelete scheduler created {} delete actions", created);
        }
    }
}
