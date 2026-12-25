package ru.posts.persistence.jdbc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.common.uuid.UuidV7;

/**
 * Claims a schedule slot, inserts the grabber run and the outbox row in one transaction. The
 * scheduler relay publishes the row; the ingest worker claims the attempt.
 */
public class GrabberRunQueueJdbc {

    public static final String EVENT_TYPE = "grabber.run";
    public static final String BROKER_ERROR = "grabber_broker_unavailable";
    public static final String BROKER_MESSAGE = "Не удалось поставить запуск в очередь";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final AutomationRuleClaimJdbc claimJdbc;

    public GrabberRunQueueJdbc(
            JdbcClient jdbc, PlatformTransactionManager transactionManager, AutomationRuleClaimJdbc claimJdbc) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.claimJdbc = claimJdbc;
    }

    public record QueuedRun(UUID runId, String traceId, String trigger, boolean existing) {}

    public record PendingRun(long outboxId, UUID ruleId, UUID runId, String trigger, String traceId) {}

    /** Inserts a queued run and its outbox row. A concurrent open run returns the existing id. */
    public QueuedRun enqueue(UUID ruleId, UUID workspaceId, String trigger, Instant now) {
        try {
            return tx.execute(status -> insert(ruleId, workspaceId, trigger, now));
        } catch (DataIntegrityViolationException ex) {
            QueuedRun existing = tx.execute(status -> findOpen(ruleId).orElse(null));
            if (existing == null) {
                throw ex;
            }
            return existing;
        }
    }

    /**
     * Claims due rules and writes each run plus outbox before the transaction commits. A broker
     * outage leaves the rows unpublished and the runs queued.
     */
    public int clearExpiredRateLimitPauses(Instant now) {
        return claimJdbc.clearExpiredRateLimitPauses(now);
    }

    public int dispatchDue(int batch, Instant now, Instant leaseUntil) {
        Integer sent = tx.execute(status -> {
            claimJdbc.clearExpiredRateLimitPauses(now);
            List<AutomationRuleClaimJdbc.DueAutomationRule> due = claimJdbc.claimDue(batch, now, leaseUntil);
            if (due == null || due.isEmpty()) {
                return 0;
            }
            for (AutomationRuleClaimJdbc.DueAutomationRule rule : due) {
                insert(rule.ruleId(), rule.workspaceId(), "scheduled", now);
            }
            return due.size();
        });
        return sent == null ? 0 : sent;
    }

    public List<PendingRun> pending(int limit) {
        return jdbc.sql(
                        """
                        SELECT id, payload::text AS payload
                        FROM outbox
                        WHERE published_at IS NULL
                          AND abandoned_at IS NULL
                          AND event_type = :eventType
                        ORDER BY id
                        LIMIT :limit
                        """)
                .param("eventType", EVENT_TYPE)
                .param("limit", limit)
                .query((rs, rowNum) -> parse(rs.getLong("id"), rs.getString("payload")))
                .list();
    }

    /**
     * Returns the new attempt number, or {@code -1} when the run is finished or another worker
     * still holds a live lease.
     */
    public int claim(UUID runId, Instant now, Instant leaseUntil) {
        List<Integer> updated = jdbc.sql(
                        """
                        UPDATE grabber_runs
                        SET status = 'running',
                            attempt_no = attempt_no + 1,
                            lease_until = :leaseUntil
                        WHERE id = :id
                          AND (
                            status = 'queued'
                            OR (
                              status = 'running'
                              AND (lease_until IS NULL OR lease_until < :now)
                            )
                          )
                        RETURNING attempt_no
                        """)
                .param("id", runId)
                .param("now", Timestamp.from(now))
                .param("leaseUntil", Timestamp.from(leaseUntil))
                .query(Integer.class)
                .list();
        return updated.isEmpty() ? -1 : updated.getFirst();
    }

    /** Row lock. False when a newer attempt already owns the run. */
    public boolean stillOwns(UUID runId, int attempt) {
        List<Integer> rows = jdbc.sql(
                        """
                        SELECT attempt_no FROM grabber_runs WHERE id = :id FOR UPDATE
                        """)
                .param("id", runId)
                .query(Integer.class)
                .list();
        return !rows.isEmpty() && rows.getFirst() != null && rows.getFirst() == attempt;
    }

    /**
     * Extends the lease while this attempt still owns a running scan. A newer attempt or a finished
     * run leaves the row unchanged.
     */
    public boolean renewLease(UUID runId, int attempt, Instant leaseUntil) {
        int updated = jdbc.sql(
                        """
                        UPDATE grabber_runs
                        SET lease_until = :leaseUntil
                        WHERE id = :id
                          AND attempt_no = :attempt
                          AND status = 'running'
                        """)
                .param("id", runId)
                .param("attempt", attempt)
                .param("leaseUntil", Timestamp.from(leaseUntil))
                .update();
        return updated > 0;
    }

    /** Increments publish attempts. After {@code maxAttempts}, the queued run becomes a hard failure. */
    public void recordFailure(long outboxId, int maxAttempts, Instant now) {
        tx.executeWithoutResult(status -> {
            List<FailureRow> rows = jdbc.sql(
                            """
                            UPDATE outbox
                            SET publish_attempts = publish_attempts + 1
                            WHERE id = :id AND published_at IS NULL AND abandoned_at IS NULL
                            RETURNING publish_attempts, aggregate_id
                            """)
                    .param("id", outboxId)
                    .query((rs, rowNum) ->
                            new FailureRow(rs.getInt("publish_attempts"), rs.getObject("aggregate_id", UUID.class)))
                    .list();
            if (rows.isEmpty() || rows.getFirst().attempts() < maxAttempts) {
                return;
            }
            jdbc.sql(
                            """
                            UPDATE outbox SET abandoned_at = :now WHERE id = :id AND abandoned_at IS NULL
                            """)
                    .param("id", outboxId)
                    .param("now", Timestamp.from(now))
                    .update();
            jdbc.sql(
                            """
                            UPDATE grabber_runs
                            SET status = 'failed',
                                error_code = :code,
                                error_message = :message,
                                finished_at = :now
                            WHERE id = :runId AND status = 'queued'
                            """)
                    .param("code", BROKER_ERROR)
                    .param("message", BROKER_MESSAGE)
                    .param("now", Timestamp.from(now))
                    .param("runId", rows.getFirst().runId())
                    .update();
        });
    }

    /** Republishes runs whose message was lost or whose worker lease expired. */
    public int republishStuck(Instant now, Instant queuedBefore) {
        Integer inserted = tx.execute(status -> jdbc.sql(
                        """
                        INSERT INTO outbox (aggregate, aggregate_id, event_type, payload)
                        SELECT 'grabber_run', r.id, :eventType,
                               jsonb_build_object(
                                   'ruleId', r.rule_id::text,
                                   'runId', r.id::text,
                                   'trigger', r.trigger,
                                   'traceId', coalesce(r.trace_id, ''))
                        FROM grabber_runs r
                        WHERE (
                            (r.status = 'running' AND (r.lease_until IS NULL OR r.lease_until < :now))
                            OR (r.status = 'queued' AND r.started_at < :queuedBefore)
                          )
                          AND NOT EXISTS (
                            SELECT 1 FROM outbox o
                            WHERE o.aggregate_id = r.id
                              AND o.event_type = :eventType
                              AND o.published_at IS NULL
                              AND o.abandoned_at IS NULL
                          )
                        """)
                .param("eventType", EVENT_TYPE)
                .param("now", Timestamp.from(now))
                .param("queuedBefore", Timestamp.from(queuedBefore))
                .update());
        return inserted == null ? 0 : inserted;
    }

    private QueuedRun insert(UUID ruleId, UUID workspaceId, String trigger, Instant now) {
        requireTrigger(trigger);
        java.util.Optional<QueuedRun> open = findOpen(ruleId);
        if (open.isPresent()) {
            return open.get();
        }
        UUID runId = UuidV7.generate();
        String traceId = UuidV7.generate().toString();
        jdbc.sql(
                        """
                        INSERT INTO grabber_runs (
                            id, rule_id, workspace_id, trigger, status, started_at,
                            sources_scanned, items_found, items_new, items_deduped, items_published,
                            trace_id, attempt_no)
                        VALUES (
                            :id, :ruleId, :workspaceId, :trigger, 'queued', :startedAt,
                            0, 0, 0, 0, 0,
                            :traceId, 0)
                        """)
                .param("id", runId)
                .param("ruleId", ruleId)
                .param("workspaceId", workspaceId)
                .param("trigger", trigger)
                .param("startedAt", Timestamp.from(now))
                .param("traceId", traceId)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO outbox (aggregate, aggregate_id, event_type, payload)
                        VALUES ('grabber_run', :runId, :eventType, CAST(:payload AS jsonb))
                        """)
                .param("runId", runId)
                .param("eventType", EVENT_TYPE)
                .param("payload", payload(ruleId, runId, trigger, traceId))
                .update();
        return new QueuedRun(runId, traceId, trigger, false);
    }

    private java.util.Optional<QueuedRun> findOpen(UUID ruleId) {
        List<QueuedRun> rows = jdbc.sql(
                        """
                        SELECT id, trace_id, trigger
                        FROM grabber_runs
                        WHERE rule_id = :ruleId AND status IN ('queued', 'running')
                        ORDER BY started_at DESC
                        LIMIT 1
                        """)
                .param("ruleId", ruleId)
                .query((rs, rowNum) -> new QueuedRun(
                        rs.getObject("id", UUID.class), rs.getString("trace_id"), rs.getString("trigger"), true))
                .list();
        return rows.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(rows.getFirst());
    }

    private static PendingRun parse(long outboxId, String payload) {
        try {
            JsonNode node = JSON.readTree(payload == null ? "{}" : payload);
            return new PendingRun(
                    outboxId,
                    UUID.fromString(node.path("ruleId").asText()),
                    UUID.fromString(node.path("runId").asText()),
                    node.path("trigger").asText("scheduled"),
                    node.path("traceId").asText(""));
        } catch (Exception ex) {
            throw new IllegalStateException("grabber run outbox payload is not readable");
        }
    }

    private static String payload(UUID ruleId, UUID runId, String trigger, String traceId) {
        return "{\"ruleId\":\""
                + ruleId
                + "\",\"runId\":\""
                + runId
                + "\",\"trigger\":\""
                + trigger
                + "\",\"traceId\":\""
                + traceId
                + "\"}";
    }

    private static void requireTrigger(String trigger) {
        if (!"manual".equals(trigger) && !"scheduled".equals(trigger) && !"retry".equals(trigger)) {
            throw new IllegalArgumentException("Unsupported grabber trigger");
        }
    }

    private record FailureRow(int attempts, UUID runId) {}
}
