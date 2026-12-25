package ru.posts.scheduler.autopub;

import java.time.Instant;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.autopub.run.AutopubRunner;

@Component
public class AutopubDispatchScheduler {

    private final AutopubRunner runner;

    public AutopubDispatchScheduler(AutopubRunner runner) {
        this.runner = runner;
    }

    @Scheduled(fixedDelayString = "${posts.scheduler.autopub-dispatch-interval-ms:15000}")
    public void dispatch() {
        runner.runDue(Instant.now());
    }
}
