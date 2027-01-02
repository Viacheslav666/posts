package ru.posts.publisher.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

/**
 * Silent safety fuse of the grabber safe auto-scheduling mode. When VK answers error 9 (flood
 * control) or 14 (captcha) for a grabber publication of a rule with the mode on, the VK account is
 * paused for 20 to 30 minutes; error 29 (rate limit reached) pauses it for 24 hours. Its remaining
 * queued grabber publications are shifted by the same pause, keeping their spacing, instead of
 * failing.
 */
@Component
public class SafeScheduleFuse {

    private static final Logger log = LoggerFactory.getLogger(SafeScheduleFuse.class);

    private final JdbcClient jdbc;

    public SafeScheduleFuse(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean isFuseError(String providerCode) {
        return "9".equals(providerCode) || "14".equals(providerCode) || "29".equals(providerCode);
    }

    static Duration pauseFor(String providerCode) {
        if ("29".equals(providerCode)) {
            return Duration.ofHours(24);
        }
        return Duration.ofMinutes(20).plusSeconds(ThreadLocalRandom.current().nextInt(10 * 60 + 1));
    }

    public record Pause(Instant until, String code) {}

    public Optional<Instant> rateLimitPauseUntil(UUID channelId, Instant now) {
        return activePause(channelId, now).map(Pause::until);
    }

    public Optional<Pause> activePause(UUID channelId, Instant now) {
        if (channelId == null) {
            return Optional.empty();
        }
        List<Pause> rows = jdbc.sql(
                        """
                        SELECT a.publish_paused_until, a.publish_pause_reason
                        FROM channels c
                        JOIN social_accounts a ON a.id = c.social_account_id
                        WHERE c.id = :id
                          AND a.publish_pause_reason IN ('vk_error_9','vk_error_14','vk_error_29')
                          AND a.publish_paused_until > :now
                        """)
                .param("id", channelId)
                .param("now", Timestamp.from(now))
                .query((rs, n) -> new Pause(
                        rs.getTimestamp(1).toInstant(), rs.getString(2).substring("vk_error_".length())))
                .list();
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    /**
     * Start of the retry window. A publication delayed by the 24-hour pause gets the normal retry
     * window after that pause ends.
     */
    public Instant retryAgeBase(UUID channelId, Instant runAt, Instant now) {
        if (runAt == null || channelId == null) {
            return runAt;
        }
        List<Instant> rows = jdbc.sql(
                        """
                        SELECT a.publish_paused_until
                        FROM channels c
                        JOIN social_accounts a ON a.id = c.social_account_id
                        WHERE c.id = :channel
                          AND a.publish_pause_reason = 'vk_error_29'
                          AND a.publish_paused_until IS NOT NULL
                        """)
                .param("channel", channelId)
                .query((rs, n) -> rs.getTimestamp(1).toInstant())
                .list();
        if (rows.isEmpty()) {
            return runAt;
        }
        Instant end = rows.getFirst();
        if (end.isAfter(now)) {
            end = now;
        }
        return end.isAfter(runAt) ? end : runAt;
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
        Duration pause = pauseFor(providerCode);
        Instant pausedUntil = now.plus(pause);
        UUID accountId = jdbc.sql("SELECT social_account_id FROM channels WHERE id = :id")
                .param("id", channelId)
                .query(UUID.class)
                .optional()
                .orElse(null);
        Duration shift = pause;
        if (accountId != null) {
            record Previous(Instant until, String reason) {}
            Previous previous = jdbc.sql(
                            """
                            SELECT publish_paused_until, publish_pause_reason
                            FROM social_accounts
                            WHERE id = :id
                            FOR UPDATE
                            """)
                    .param("id", accountId)
                    .query((rs, n) -> {
                        Timestamp until = rs.getTimestamp("publish_paused_until");
                        return new Previous(
                                until == null ? null : until.toInstant(), rs.getString("publish_pause_reason"));
                    })
                    .optional()
                    .orElse(new Previous(null, null));
            boolean longPauseActive = "vk_error_29".equals(previous.reason())
                    && previous.until() != null
                    && previous.until().isAfter(now);
            if (longPauseActive) {
                // Concurrent in-flight errors must not add another full day to the whole queue.
                if (pausedUntil.isAfter(previous.until())) {
                    shift = Duration.between(previous.until(), pausedUntil);
                } else {
                    shift = Duration.ZERO;
                    pausedUntil = previous.until();
                }
            }
            String reason = longPauseActive ? previous.reason() : "vk_error_" + providerCode;
            jdbc.sql(
                            """
                            UPDATE social_accounts
                            SET publish_paused_until = GREATEST(coalesce(publish_paused_until, :until), :until),
                                publish_pause_reason = :reason
                            WHERE id = :id
                            """)
                    .param("until", Timestamp.from(pausedUntil))
                    .param("reason", reason)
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

        int shifted;
        VkGrabberQueueJdbc safeQueue = accountId != null ? new VkGrabberQueueJdbc(jdbc) : null;
        if (safeQueue != null && safeQueue.isModeEnabled(accountId)) {
            final Instant resumeAt = pausedUntil;
            List<VkGrabberQueueJdbc.DeliveryRef> pending = jdbc.sql(
                            """
                            SELECT p.id, p.run_at
                            FROM publications p
                            JOIN posts po ON po.id = p.post_id
                            JOIN channels c ON c.id = p.channel_id
                            JOIN social_accounts sa ON sa.id = c.social_account_id
                            WHERE c.social_account_id = :accountId
                              AND sa.grabber_safe_queue_enabled = true
                              AND sa.grabber_safe_queue_enabled_at IS NOT NULL
                              AND p.created_at >= sa.grabber_safe_queue_enabled_at
                              AND p.network = 'vk'
                              AND coalesce(po.content_kind, 'post') <> 'story'
                              AND po.source_type IN ('grabber', 'rss')
                              AND p.id <> :id
                              AND p.state IN ('pending', 'failed_retryable')
                            ORDER BY coalesce(p.safe_queue_slot_at, p.next_attempt_at, p.run_at), p.id
                            """)
                    .param("accountId", accountId)
                    .param("id", publicationId)
                    .query((rs, rowNum) -> new VkGrabberQueueJdbc.DeliveryRef(
                            rs.getObject("id", UUID.class),
                            rs.getTimestamp("run_at").toInstant(),
                            resumeAt))
                    .list();
            shifted = safeQueue.replanAccountDeliveries(
                    accountId, pending, pausedUntil, "safe_schedule_pause_vk_" + providerCode, now, null);
        } else {
            shifted = jdbc.sql(
                            """
                            UPDATE publications p
                            SET next_attempt_at = GREATEST(coalesce(p.next_attempt_at, p.run_at), :now) + make_interval(secs => :pause)
                            FROM posts po
                            WHERE po.id = p.post_id
                              AND po.source_type IN ('grabber', 'rss')
                              AND p.id <> :id
                              AND p.state IN ('pending', 'failed_retryable')
                              AND """
                                    + " " + scope)
                    .param("now", Timestamp.from(now))
                    .param("pause", (double) shift.toSeconds())
                    .param("id", publicationId)
                    .param("scope", scopeId)
                    .update();
        }
        log.info(
                "Safe schedule fuse: VK error {} on channel {}, paused until {}, shifted {}",
                providerCode,
                channelId,
                pausedUntil,
                shifted);
        return new Result(pausedUntil, shifted);
    }
}
