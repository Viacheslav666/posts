package ru.posts.grabber.dispatch;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import ru.posts.grabber.GrabberRunProcessor;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.messaging.ingest.GrabberRunCommand;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;

/** Claims one attempt and runs the scan. A duplicate delivery does not start a second scan. */
@Service
@Profile("!openapi")
public class GrabberRunWorker {

    private static final Logger log = LoggerFactory.getLogger(GrabberRunWorker.class);

    private final GrabberRunQueueJdbc queue;
    private final GrabberRunProcessor processor;
    private final GrabberProperties properties;

    public GrabberRunWorker(GrabberRunQueueJdbc queue, GrabberRunProcessor processor, GrabberProperties properties) {
        this.queue = queue;
        this.processor = processor;
        this.properties = properties;
    }

    public void handle(GrabberRunCommand command) {
        if (command == null || command.runId() == null || command.ruleId() == null) {
            return;
        }
        Duration lease = properties.getRunLease();
        Instant now = Instant.now();
        int attempt = queue.claim(command.runId(), now, now.plus(lease));
        if (attempt < 0) {
            log.info("Grabber run not claimed runId={} trigger={}", command.runId(), command.trigger());
            return;
        }
        try {
            processor.process(command.ruleId(), command.runId(), command.trigger(), command.traceId(), attempt);
        } catch (GrabberAttemptLostException ex) {
            log.info("Grabber run attempt superseded runId={} attempt={}", command.runId(), attempt);
        }
    }

    public void handle(UUID ruleId, UUID runId, String trigger, String traceId) {
        handle(new GrabberRunCommand(ruleId, runId, trigger, traceId));
    }
}
