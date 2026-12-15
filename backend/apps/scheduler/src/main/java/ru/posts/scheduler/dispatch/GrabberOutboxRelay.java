package ru.posts.scheduler.dispatch;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import ru.posts.messaging.ingest.GrabberRunCommand;
import ru.posts.messaging.topology.IngestTopology;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;
import ru.posts.persistence.jdbc.OutboxRelayJdbc;
import ru.posts.scheduler.config.SchedulerProperties;

/** Publishes grabber.run outbox rows to ingest. A broker failure leaves the run queued. */
@Service
public class GrabberOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(GrabberOutboxRelay.class);

    private final GrabberRunQueueJdbc queue;
    private final OutboxRelayJdbc outboxRelayJdbc;
    private final RabbitTemplate rabbitTemplate;
    private final SchedulerProperties properties;

    public GrabberOutboxRelay(
            GrabberRunQueueJdbc queue,
            OutboxRelayJdbc outboxRelayJdbc,
            RabbitTemplate rabbitTemplate,
            SchedulerProperties properties) {
        this.queue = queue;
        this.outboxRelayJdbc = outboxRelayJdbc;
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
    }

    public int relayBatch() {
        int limit = Math.max(1, properties.outboxRelayBatchSize());
        int maxAttempts = Math.max(1, properties.grabberOutboxMaxAttempts());
        var rows = queue.pending(limit);
        if (rows.isEmpty()) {
            return 0;
        }
        int published = 0;
        long timeoutMs = properties.confirmTimeout().toMillis();
        for (GrabberRunQueueJdbc.PendingRun row : rows) {
            try {
                GrabberRunCommand command =
                        new GrabberRunCommand(row.ruleId(), row.runId(), row.trigger(), row.traceId());
                CorrelationData correlation = new CorrelationData("grabber-outbox-" + row.outboxId());
                rabbitTemplate.convertAndSend(
                        IngestTopology.INGEST_EXCHANGE, IngestTopology.GRABBER_ROUTING_KEY, command, correlation);
                CorrelationData.Confirm confirm = correlation.getFuture().get(timeoutMs, TimeUnit.MILLISECONDS);
                if (confirm == null || !confirm.isAck()) {
                    log.warn("Grabber outbox {} was not confirmed", row.outboxId());
                    queue.recordFailure(row.outboxId(), maxAttempts, Instant.now());
                    continue;
                }
                if (outboxRelayJdbc.markPublished(row.outboxId(), Instant.now())) {
                    published++;
                }
            } catch (Exception ex) {
                log.warn(
                        "Grabber outbox relay failed id={} type={}",
                        row.outboxId(),
                        ex.getClass().getSimpleName());
                queue.recordFailure(row.outboxId(), maxAttempts, Instant.now());
            }
        }
        return published;
    }

    public int republishStuck() {
        Instant now = Instant.now();
        return queue.republishStuck(now, now.minus(Duration.ofSeconds(30)));
    }
}
