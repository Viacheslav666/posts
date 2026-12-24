package ru.posts.persistence.jdbc;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Read model for the ORD marked-posts registry. */
public class OrdMarkedPostRegistryJdbc {

    public record MarkedPostRow(
            UUID creativeId,
            UUID postId,
            UUID publicationId,
            UUID channelId,
            String channelTitle,
            String network,
            String erid,
            String markingStatus,
            String advertiserName,
            String advertiserInn,
            String provider,
            Instant publishedAt,
            boolean autoDeleteAfterPeriod,
            int displayPeriodDays,
            Instant displayStartedAt,
            Instant displayEndedAt,
            Instant deleteRunAt,
            String deleteActionState) {}

    public record DuePublication(
            UUID publicationId, Instant publicationRunAt, UUID workspaceId, UUID postId, String remotePostId) {}

    private final JdbcClient jdbc;

    public OrdMarkedPostRegistryJdbc(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<MarkedPostRow> list(UUID workspaceId) {
        return jdbc.sql(
                        """
                        SELECT c.id AS creative_id,
                               c.post_id,
                               p.id AS publication_id,
                               p.channel_id,
                               ch.title AS channel_title,
                               p.network,
                               c.erid,
                               c.status AS marking_status,
                               c.advertiser_name,
                               c.advertiser_inn,
                               c.provider,
                               p.published_at,
                               c.auto_delete_after_period,
                               c.display_period_days,
                               c.display_started_at,
                               c.display_ended_at,
                               sa.run_at AS delete_run_at,
                               sa.state AS delete_action_state
                        FROM ord_creatives c
                        LEFT JOIN publications p
                          ON p.post_id = c.post_id
                         AND p.workspace_id = c.workspace_id
                        LEFT JOIN channels ch ON ch.id = p.channel_id
                        LEFT JOIN LATERAL (
                            SELECT a.run_at, a.state
                            FROM scheduled_actions a
                            WHERE a.publication_id = p.id
                              AND a.publication_run_at = p.run_at
                              AND a.kind IN ('delete', 'delete_story')
                            ORDER BY a.created_at DESC
                            LIMIT 1
                        ) sa ON TRUE
                        WHERE c.workspace_id = :workspaceId
                        ORDER BY COALESCE(p.published_at, c.registered_at, c.created_at) DESC NULLS LAST
                        """)
                .param("workspaceId", workspaceId)
                .query((rs, rowNum) -> new MarkedPostRow(
                        rs.getObject("creative_id", UUID.class),
                        rs.getObject("post_id", UUID.class),
                        rs.getObject("publication_id", UUID.class),
                        rs.getObject("channel_id", UUID.class),
                        rs.getString("channel_title"),
                        rs.getString("network"),
                        rs.getString("erid"),
                        rs.getString("marking_status"),
                        rs.getString("advertiser_name"),
                        rs.getString("advertiser_inn"),
                        rs.getString("provider"),
                        toInstant(rs.getTimestamp("published_at")),
                        rs.getBoolean("auto_delete_after_period"),
                        rs.getInt("display_period_days"),
                        toInstant(rs.getTimestamp("display_started_at")),
                        toInstant(rs.getTimestamp("display_ended_at")),
                        toInstant(rs.getTimestamp("delete_run_at")),
                        rs.getString("delete_action_state")))
                .list();
    }

    public List<DuePublication> findDuePublications(Instant now) {
        return jdbc.sql(
                        """
                        SELECT p.id AS publication_id,
                               p.run_at AS publication_run_at,
                               p.workspace_id,
                               p.post_id,
                               p.remote_post_id
                        FROM ord_creatives c
                        JOIN publications p
                          ON p.post_id = c.post_id
                         AND p.workspace_id = c.workspace_id
                        WHERE c.auto_delete_after_period = TRUE
                          AND c.display_ended_at IS NULL
                          AND c.display_started_at IS NOT NULL
                          AND p.state = 'succeeded'
                          AND p.published_at IS NOT NULL
                          AND (c.display_started_at + make_interval(days => GREATEST(c.display_period_days, 1))) <= :now
                          AND NOT EXISTS (
                              SELECT 1
                              FROM scheduled_actions a
                              WHERE a.publication_id = p.id
                                AND a.publication_run_at = p.run_at
                                AND a.kind IN ('delete', 'delete_story')
                                AND a.state IN ('pending', 'queued', 'in_progress', 'succeeded')
                          )
                        """)
                .param("now", Timestamp.from(now))
                .query((rs, rowNum) -> new DuePublication(
                        rs.getObject("publication_id", UUID.class),
                        toInstant(rs.getTimestamp("publication_run_at")),
                        rs.getObject("workspace_id", UUID.class),
                        rs.getObject("post_id", UUID.class),
                        rs.getString("remote_post_id")))
                .list();
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
