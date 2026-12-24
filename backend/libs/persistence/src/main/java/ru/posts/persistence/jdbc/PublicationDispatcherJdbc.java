package ru.posts.persistence.jdbc;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hot-path dispatcher queries (ADR-0004 / ADR-0007). Uses {@link JdbcClient} + {@code FOR UPDATE
 * SKIP LOCKED}, not JPA.
 *
 * <p>{@code run_at} must be due: {@code next_attempt_at} may delay a retry, but it must not pull a
 * future scheduled slot into the current dispatch batch.
 */
public class PublicationDispatcherJdbc {

    private static final String CLAIM_DUE =
            """
            WITH due AS (
              SELECT id, run_at
              FROM publications
              WHERE state IN ('pending', 'failed_retryable')
                AND run_at <= :horizon
                AND (next_attempt_at IS NULL OR next_attempt_at <= :horizon)
              ORDER BY coalesce(next_attempt_at, run_at)
              LIMIT :batchSize
              FOR UPDATE SKIP LOCKED
            )
            UPDATE publications p
            SET state = 'queued',
                locked_until = :lockedUntil
            FROM due
            WHERE p.id = due.id AND p.run_at = due.run_at
            RETURNING p.id, p.run_at, p.network, p.workspace_id, p.post_id
            """;

    private final JdbcClient jdbcClient;

    public PublicationDispatcherJdbc(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional
    public List<PublicationDispatchRow> claimDue(int batchSize, Duration lockTtl, Duration lookAhead) {
        Instant horizon = Instant.now().plus(lookAhead);
        Instant lockedUntil = Instant.now().plus(lockTtl);
        List<PublicationDispatchRow> rows = jdbcClient
                .sql(CLAIM_DUE)
                .param("horizon", Timestamp.from(horizon))
                .param("batchSize", batchSize)
                .param("lockedUntil", Timestamp.from(lockedUntil))
                .query((rs, rowNum) -> new PublicationDispatchRow(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("run_at").toInstant(),
                        rs.getString("network"),
                        rs.getObject("workspace_id", UUID.class),
                        rs.getObject("post_id", UUID.class)))
                .list();
        rows.stream()
                .map(PublicationDispatchRow::postId)
                .filter(Objects::nonNull)
                .distinct()
                .forEach(postId -> PostStatusRefresher.refresh(jdbcClient, postId));
        return rows;
    }
}
