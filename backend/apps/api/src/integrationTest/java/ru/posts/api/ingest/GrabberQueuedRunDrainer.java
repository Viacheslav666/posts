package ru.posts.api.ingest;

import java.time.Instant;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import ru.posts.grabber.dispatch.GrabberRunWorker;
import ru.posts.messaging.ingest.GrabberRunCommand;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;
import ru.posts.persistence.jdbc.OutboxRelayJdbc;

/**
 * Test stand-in for the scheduler relay and the ingest listener. Production HTTP requests only
 * enqueue; this drains the same outbox rows through {@link GrabberRunWorker}.
 */
@Component
@Profile("test")
public class GrabberQueuedRunDrainer {

    private final GrabberRunQueueJdbc queue;
    private final GrabberRunWorker worker;
    private final OutboxRelayJdbc outbox;

    public GrabberQueuedRunDrainer(GrabberRunQueueJdbc queue, GrabberRunWorker worker, OutboxRelayJdbc outbox) {
        this.queue = queue;
        this.worker = worker;
        this.outbox = outbox;
    }

    public int drain() {
        List<GrabberRunQueueJdbc.PendingRun> rows = queue.pending(100);
        for (GrabberRunQueueJdbc.PendingRun row : rows) {
            worker.handle(new GrabberRunCommand(row.ruleId(), row.runId(), row.trigger(), row.traceId()));
            outbox.markPublished(row.outboxId(), Instant.now());
        }
        return rows.size();
    }

    /** Drops leftover rows so a later drain does not scan rules from a previous test. */
    public void discardPending() {
        for (GrabberRunQueueJdbc.PendingRun row : queue.pending(200)) {
            outbox.markPublished(row.outboxId(), Instant.now());
        }
    }
}
