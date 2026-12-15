package ru.posts.grabber.dispatch;

import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;

@Component
@Profile("!openapi")
public class JdbcGrabberAttemptGuard implements GrabberAttemptGuard {

    private final GrabberRunQueueJdbc queue;

    public JdbcGrabberAttemptGuard(GrabberRunQueueJdbc queue) {
        this.queue = queue;
    }

    @Override
    public boolean stillOwns(UUID runId, int attempt) {
        return queue.stillOwns(runId, attempt);
    }

    @Override
    public boolean renewLease(UUID runId, int attempt, Instant leaseUntil) {
        return queue.renewLease(runId, attempt, leaseUntil);
    }
}
