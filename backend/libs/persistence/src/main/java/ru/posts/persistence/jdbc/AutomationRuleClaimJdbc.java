package ru.posts.persistence.jdbc;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Claims due grabber/rss automation rules with {@code FOR UPDATE SKIP LOCKED} for distributed
 * scheduler instances (100k users ×3).
 */
public class AutomationRuleClaimJdbc {

    static final String CLAIM_DUE =
            """
            WITH due AS (
              SELECT id
              FROM automation_rules
              WHERE status = 'active'
                AND (:multi OR coalesce(cardinality(target_channel_ids), 1) <= 1)
                AND type IN ('grabber', 'rss')
                AND next_run_at IS NOT NULL
                AND next_run_at <= :now
                AND (rate_limit_paused_until IS NULL OR rate_limit_paused_until <= :now)
                AND NOT EXISTS (
                  SELECT 1 FROM grabber_runs gr
                  WHERE gr.rule_id = automation_rules.id
                    AND gr.status IN ('queued', 'running')
                )
              ORDER BY next_run_at
              LIMIT :batchSize
              FOR UPDATE SKIP LOCKED
            )
            UPDATE automation_rules r
            SET next_run_at = :leaseUntil,
                updated_at = :now
            FROM due
            WHERE r.id = due.id
            RETURNING r.id, r.workspace_id, r.type,
                      coalesce((r.config->>'scan_interval_minutes')::int, 180) AS scan_interval_minutes
            """;

    static final String CLEAR_EXPIRED_PAUSES =
            """
            UPDATE automation_rules
            SET rate_limit_paused_until = NULL,
                rate_limit_pause_reason = NULL,
                updated_at = :now
            WHERE rate_limit_paused_until IS NOT NULL
              AND rate_limit_paused_until <= :now
            """;

    private final JdbcClient jdbcClient;

    private final boolean multi;

    public AutomationRuleClaimJdbc(JdbcClient jdbcClient, boolean multi) {
        this.multi = multi;
        this.jdbcClient = jdbcClient;
    }

    @Transactional
    public List<DueAutomationRule> claimDue(int batchSize, Instant now, Instant leaseUntil) {
        return jdbcClient
                .sql(CLAIM_DUE)
                .param("multi", multi)
                .param("now", Timestamp.from(now))
                .param("batchSize", batchSize)
                .param("leaseUntil", Timestamp.from(leaseUntil))
                .query((rs, rowNum) -> new DueAutomationRule(
                        rs.getObject("id", UUID.class),
                        rs.getObject("workspace_id", UUID.class),
                        rs.getString("type"),
                        rs.getInt("scan_interval_minutes")))
                .list();
    }

    /**
     * Clears expired VK cooldown pauses so the next claim can resume polling. Consecutive hit
     * counters stay until a successful scan.
     */
    @Transactional
    public int clearExpiredRateLimitPauses(Instant now) {
        return jdbcClient
                .sql(CLEAR_EXPIRED_PAUSES)
                .param("now", Timestamp.from(now))
                .update();
    }

    public record DueAutomationRule(UUID ruleId, UUID workspaceId, String type, int scanIntervalMinutes) {}
}
