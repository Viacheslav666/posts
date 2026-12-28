package ru.posts.publisher.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Silent safety fuse of the grabber safe auto-scheduling mode. When VK answers error 9 (flood
 * control) or 14 (captcha) for a grabber publication of a rule with the mode on, the VK account is
 * paused for 20 to 30 minutes and its remaining queued grabber publications are shifted by the same
 * pause, keeping their spacing, instead of failing.
 */
@Component
public class SafeScheduleFuse {

    private static final Logger log = LoggerFactory.getLogger(SafeScheduleFuse.class);

    private final JdbcClient jdbc;

    public SafeScheduleFuse(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean isFuseError(String providerCode) {
        return "9".equals(providerCode) || "14".equals(providerCode);
    }

    /** True when the publication belongs to a grabber/rss rule with safe auto-scheduling enabled. */
    public boolean appliesTo(UUID postId) {
        if (postId == null) {
            return false;
        }
        List<Boolean> rows = jdbc.sql(
                        """
                        SELECT coalesce((r.config -> 'schedule' ->> 'safe_auto_schedule')::boolean, false)
                        FROM posts p
                        JOIN automation_rules r ON r.id = CAST(p.source_ref ->> 'ruleId' AS uuid)
                        WHERE p.id = :postId AND p.source_type IN ('grabber', 'rss')
                          AND p.source_ref ->> 'ruleId' IS NOT NULL
                        """)
                .param("postId", postId)
                .query(Boolean.class)
                .list();
        return !rows.isEmpty() && Boolean.TRUE.equals(rows.getFirst());
    }

    public record Result(Instant pausedUntil, int shifted) {}

    /**
     * Pauses the account of {@code channelId} and shifts the failed publication plus the remaining
     * queued grabber publications of that account.
     */
    @Transactional
    public Result trip(UUID publicationId, Instant publicationRunAt, UUID channelId, String providerCode, Instant now) {
        Duration pause =
                Duration.ofMinutes(20).plusSeconds(ThreadLocalRandom.current().nextInt(10 * 60 + 1));
        Instant pausedUntil = now.plus(pause);
        UUID accountId = jdbc.sql("SELECT social_account_id FROM channels WHERE id = :id")
                .param("id", channelId)
                .query(UUID.class)
                .optional()
                .orElse(null);
        if (accountId != null) {
            jdbc.sql(
                            """
                            UPDATE social_accounts
                            SET publish_paused_until = GREATEST(coalesce(publish_paused_until, :until), :until),
                                publish_pause_reason = :reason
                            WHERE id = :id
                            """)
                    .param("until", Timestamp.from(pausedUntil))
                    .param("reason", "vk_error_" + providerCode)
                    .param("id", accountId)
                    .update();
        }
        String scope = accountId != null
                ? "p.channel_id IN (SELECT id FROM channels WHERE social_account_id = :scope)"
                : "p.channel_id = :scope";
        UUID scopeId = accountId != null ? accountId : channelId;

        // The publication that hit the error goes back to the queue after the pause.
        jdbc.sql(
                        """
                        UPDATE publications
                        SET state = 'failed_retryable',
                            next_attempt_at = :until,
                            error_code = :code,
                            error_message = :message,
                            locked_by = NULL,
                            locked_until = NULL
                        WHERE id = :id AND run_at = :runAt
                        """)
                .param("until", Timestamp.from(pausedUntil))
                .param("code", "safe_schedule_pause_vk_" + providerCode)
                .param("message", "VK вернул ошибку " + providerCode + ". Публикация продолжится после паузы.")
                .param("id", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .update();

        int shifted = jdbc.sql(
                        """
                        UPDATE publications p
                        SET next_attempt_at = GREATEST(coalesce(p.next_attempt_at, p.run_at), :now) + make_interval(secs => :pause)
                        FROM posts po
                        WHERE po.id = p.post_id
                          AND po.source_type IN ('grabber', 'rss')
                          AND p.id <> :id
                          AND p.state IN ('pending', 'failed_retryable')
                          AND """
                                + scope)
                .param("now", Timestamp.from(now))
                .param("pause", (double) pause.toSeconds())
                .param("id", publicationId)
                .param("scope", scopeId)
                .update();
        log.info(
                "Safe schedule fuse: VK error {} on channel {}, paused until {}, shifted {}",
                providerCode,
                channelId,
                pausedUntil,
                shifted);
        return new Result(pausedUntil, shifted);
    }
}
