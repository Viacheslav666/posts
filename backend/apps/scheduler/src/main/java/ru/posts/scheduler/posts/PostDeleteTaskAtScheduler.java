package ru.posts.scheduler.posts;

import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class PostDeleteTaskAtScheduler {

    private final PostDeleteTaskAtCleanupService cleanupService;

    public PostDeleteTaskAtScheduler(PostDeleteTaskAtCleanupService cleanupService) {
        this.cleanupService = cleanupService;
    }

    @Scheduled(fixedDelayString = "${posts.scheduler.delete-task-at-interval-ms:15000}")
    @SchedulerLock(name = "postDeleteTaskAt", lockAtMostFor = "25s", lockAtLeastFor = "5s")
    public void archiveDueTasks() {
        cleanupService.archiveDue(Instant.now());
    }
}
