package ru.posts.persistence.jdbc;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Rolls publication states up to {@code posts.status}. */
public final class PostStatusRefresher {

    private PostStatusRefresher() {}

    public static void refreshByPublication(JdbcClient jdbc, UUID publicationId, Instant runAt) {
        UUID postId = jdbc.sql("SELECT post_id FROM publications WHERE id = :id AND run_at = :runAt")
                .param("id", publicationId)
                .param("runAt", Timestamp.from(runAt))
                .query(UUID.class)
                .optional()
                .orElse(null);
        if (postId != null) {
            refresh(jdbc, postId);
        }
    }

    public static void refresh(JdbcClient jdbc, UUID postId) {
        List<UUID> locked = jdbc.sql("SELECT id FROM posts WHERE id = :postId FOR UPDATE")
                .param("postId", postId)
                .query(UUID.class)
                .list();
        if (locked.isEmpty()) {
            return;
        }
        Instant scheduledAt = jdbc.sql("SELECT scheduled_at FROM posts WHERE id = :postId")
                .param("postId", postId)
                .query((rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("scheduled_at");
                    return ts == null ? null : ts.toInstant();
                })
                .optional()
                .orElse(null);
        boolean scheduledInFuture = scheduledAt != null && scheduledAt.isAfter(Instant.now());
        List<String> states = jdbc.sql("SELECT state FROM publications WHERE post_id = :postId")
                .param("postId", postId)
                .query(String.class)
                .list();
        String status = PostPublicationRollup.aggregate(states, scheduledInFuture);
        if (status == null) {
            return;
        }
        jdbc.sql(
                        """
                        UPDATE posts
                        SET status = :status, updated_at = now()
                        WHERE id = :postId
                          AND deleted_at IS NULL
                          AND status IN (
                            'scheduled', 'queued', 'publishing', 'published',
                            'partially_published', 'failed'
                          )
                        """)
                .param("status", status)
                .param("postId", postId)
                .update();
        if (states.size() > 1 && ("failed".equals(status) || "partially_published".equals(status))) {
            jdbc.sql(
                            """
                    UPDATE grabber_items SET status = 'publish_failed', updated_at = now()
                    WHERE post_id = :postId AND status IN ('scheduled', 'approved')
                    """)
                    .param("postId", postId)
                    .update();
        }
    }
}
