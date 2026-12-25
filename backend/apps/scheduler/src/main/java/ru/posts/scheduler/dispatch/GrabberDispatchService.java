package ru.posts.scheduler.dispatch;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;
import ru.posts.scheduler.config.SchedulerProperties;

/** Claims due automation_rules and writes a queued run plus outbox row in one transaction. */
@Service
public class GrabberDispatchService {

    private static final Logger log = LoggerFactory.getLogger(GrabberDispatchService.class);

    private final GrabberRunQueueJdbc queue;
    private final SchedulerProperties properties;

    public GrabberDispatchService(GrabberRunQueueJdbc queue, SchedulerProperties properties) {
        this.queue = queue;
        this.properties = properties;
    }

    public int dispatchDueRules() {
        Instant now = Instant.now();
        Instant leaseUntil = now.plus(15, ChronoUnit.MINUTES);
        int resumed = queue.clearExpiredRateLimitPauses(now);
        int sent = queue.dispatchDue(Math.min(100, properties.batchSize()), now, leaseUntil);
        if (resumed > 0) {
            log.debug("Cleared {} expired grabber VK rate-limit pauses", resumed);
        }
        int republished = queue.republishStuck(now, now.minusSeconds(30));
        if (sent > 0 || republished > 0) {
            log.debug("Queued {} grabber runs, republished {}", sent, republished);
        }
        return sent;
    }
}
