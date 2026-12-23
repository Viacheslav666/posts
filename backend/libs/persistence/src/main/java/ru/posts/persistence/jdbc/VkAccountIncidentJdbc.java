package ru.posts.persistence.jdbc;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account-level VK permission incidents. One social account can own thousands of channels, so
 * pause, park and notify run once per account rather than once per publication.
 */
public class VkAccountIncidentJdbc {

    /**
     * Shared channel {@code status_reason} when the VK ID token has no {@code wall} grant. Refresh and
     * reconnect both write this text so {@link #restoreChannelsAfterWall(UUID)} can find the rows.
     */
    public static final String WALL_SCOPE_MISSING_REASON =
            "VK не выдал приложению право wall: публикация на стену сообщества недоступна. После одобрения прав со стороны VK переподключите канал.";

    /**
     * Reason written by the first P0 refresh path. Restore still matches it so channels paused
     * before the shared constant return to {@code active} when {@code wall} comes back.
     */
    public static final String WALL_SCOPE_MISSING_REFRESH_REASON =
            "VK ID returned a token without wall. Publishing is paused until the channel is reconnected.";

    private final JdbcClient jdbcClient;

    public VkAccountIncidentJdbc(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @SuppressWarnings("ArrayRecordComponent")
    public record AccountPublishState(
            UUID accountId,
            UUID workspaceId,
            String[] scopes,
            boolean scopesConfirmed,
            String[] lostScopes,
            String connectionState,
            boolean publishingPaused,
            boolean refreshUncertain,
            int tokenVersion) {}

    public AccountPublishState load(UUID accountId) {
        if (accountId == null) {
            return null;
        }
        return jdbcClient
                .sql(
                        """
                        SELECT id, workspace_id, scopes, scopes_confirmed, lost_scopes,
                               connection_state, publishing_paused, refresh_uncertain, token_version
                        FROM social_accounts
                        WHERE id = :id
                        """)
                .param("id", accountId)
                .query((rs, rowNum) -> new AccountPublishState(
                        rs.getObject("id", UUID.class),
                        rs.getObject("workspace_id", UUID.class),
                        readScopes(rs.getArray("scopes")),
                        rs.getBoolean("scopes_confirmed"),
                        readScopes(rs.getArray("lost_scopes")),
                        rs.getString("connection_state"),
                        rs.getBoolean("publishing_paused"),
                        rs.getBoolean("refresh_uncertain"),
                        rs.getInt("token_version")))
                .optional()
                .orElse(null);
    }

    /** Marks community channels that need {@code wall}. Does not delete tokens or posts. */
    @Transactional
    public int markChannelsMissingWall(UUID accountId, String reason) {
        return jdbcClient
                .sql(
                        """
                        UPDATE channels
                        SET status = 'no_permissions',
                            status_reason = :reason,
                            updated_at = now()
                        WHERE social_account_id = :accountId
                          AND deleted_at IS NULL
                          AND network = 'vk'
                          AND status <> 'disabled'
                        """)
                .param("accountId", accountId)
                .param("reason", truncate(reason, 500))
                .update();
    }

    @Transactional
    public int restoreChannelsAfterWall(UUID accountId) {
        return jdbcClient
                .sql(
                        """
                        UPDATE channels
                        SET status = 'active',
                            status_reason = NULL,
                            updated_at = now()
                        WHERE social_account_id = :accountId
                          AND deleted_at IS NULL
                          AND network = 'vk'
                          AND status = 'no_permissions'
                          AND (
                            status_reason LIKE 'VK не выдал приложению право wall%'
                            OR status_reason LIKE 'VK ID returned a token without wall%'
                          )
                        """)
                .param("accountId", accountId)
                .update();
    }

    /**
     * Parks unfinished publications. Succeeded rows stay succeeded. Media and grabber rows are not
     * deleted.
     */
    @Transactional
    public int parkWaitingPermissions(UUID accountId, String errorCode, String message) {
        return jdbcClient
                .sql(
                        """
                        UPDATE publications p
                        SET state = 'waiting_permissions',
                            error_code = :errorCode,
                            error_message = :message,
                            locked_by = NULL,
                            locked_until = NULL,
                            next_attempt_at = NULL
                        FROM channels c
                        WHERE p.channel_id = c.id
                          AND c.social_account_id = :accountId
                          AND p.state IN ('pending', 'queued', 'failed_retryable', 'in_progress', 'waiting_for_channel')
                        """)
                .param("accountId", accountId)
                .param("errorCode", errorCode)
                .param("message", truncate(message, 1000))
                .update();
    }

    /** Parks only publications whose post still has media ids, used when {@code photos} is lost. */
    @Transactional
    public int parkMediaWaitingPermissions(UUID accountId, String errorCode, String message) {
        return jdbcClient
                .sql(
                        """
                        UPDATE publications p
                        SET state = 'waiting_permissions',
                            error_code = :errorCode,
                            error_message = :message,
                            locked_by = NULL,
                            locked_until = NULL,
                            next_attempt_at = NULL
                        FROM channels c, posts po
                        WHERE p.channel_id = c.id
                          AND po.id = p.post_id
                          AND c.social_account_id = :accountId
                          AND p.state IN ('pending', 'queued', 'failed_retryable', 'in_progress', 'waiting_for_channel')
                          AND (
                            coalesce(po.base_content -> 'mediaIds', '[]'::jsonb) <> '[]'::jsonb
                            OR EXISTS (
                              SELECT 1 FROM post_variants pv
                              WHERE pv.id = p.variant_id
                                AND coalesce(pv.content -> 'mediaIds', '[]'::jsonb) <> '[]'::jsonb
                            )
                          )
                        """)
                .param("accountId", accountId)
                .param("errorCode", errorCode)
                .param("message", truncate(message, 1000))
                .update();
    }

    public int countLinkedChannels(UUID accountId) {
        if (accountId == null) {
            return 0;
        }
        Integer count = jdbcClient
                .sql(
                        """
                        SELECT count(*) FROM channels
                        WHERE social_account_id = :accountId
                          AND deleted_at IS NULL
                          AND network = 'vk'
                          AND status <> 'disabled'
                        """)
                .param("accountId", accountId)
                .query(Integer.class)
                .optional()
                .orElse(0);
        return count == null ? 0 : count;
    }

    public int countWaitingPermissions(UUID accountId) {
        return countWaiting(accountId);
    }

    public int countOverdueWaitingPermissions(UUID accountId, Instant now) {
        if (accountId == null) {
            return 0;
        }
        Instant cutoff = now == null ? Instant.now() : now;
        Integer count = jdbcClient
                .sql(
                        """
                        SELECT count(*) FROM publications p
                        JOIN channels c ON c.id = p.channel_id
                        WHERE c.social_account_id = :accountId
                          AND p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                          AND p.run_at < :cutoff
                        """)
                .param("accountId", accountId)
                .param("cutoff", Timestamp.from(cutoff))
                .query(Integer.class)
                .optional()
                .orElse(0);
        return count == null ? 0 : count;
    }

    public long countAccountsMissingScopes() {
        Long count = jdbcClient
                .sql(
                        """
                        SELECT count(*) FROM social_accounts
                        WHERE network = 'vk'
                          AND (
                            connection_state IN ('MISSING_REQUIRED_SCOPES', 'PARTIAL_PERMISSIONS')
                            OR coalesce(cardinality(lost_scopes), 0) > 0
                          )
                        """)
                .query(Long.class)
                .optional()
                .orElse(0L);
        return count == null ? 0L : count;
    }

    public long countPublicationsWaitingPermissions() {
        Long count = jdbcClient
                .sql("SELECT count(*) FROM publications WHERE state = 'waiting_permissions'")
                .query(Long.class)
                .optional()
                .orElse(0L);
        return count == null ? 0L : count;
    }

    /** Returns parked publications to {@code pending} without creating duplicates. */
    @Transactional
    public int resumeWaitingPermissions(UUID accountId) {
        List<UUID> postIds = jdbcClient
                .sql(
                        """
                        UPDATE publications p
                        SET state = 'pending',
                            error_code = NULL,
                            error_message = NULL,
                            next_attempt_at = now(),
                            locked_by = NULL,
                            locked_until = NULL
                        FROM channels c
                        WHERE p.channel_id = c.id
                          AND c.social_account_id = :accountId
                          AND p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                        RETURNING p.post_id
                        """)
                .param("accountId", accountId)
                .query(UUID.class)
                .list();
        postIds.stream().distinct().forEach(postId -> PostStatusRefresher.refresh(jdbcClient, postId));
        return postIds.size();
    }

    /**
     * Resumes only publications whose post has no media. Used when {@code wall} is present and
     * {@code photos} is still missing.
     */
    @Transactional
    public int resumeNonMediaWaitingPermissions(UUID accountId) {
        List<UUID> postIds = jdbcClient
                .sql(
                        """
                        UPDATE publications p
                        SET state = 'pending',
                            error_code = NULL,
                            error_message = NULL,
                            next_attempt_at = now(),
                            locked_by = NULL,
                            locked_until = NULL
                        FROM channels c, posts po
                        WHERE p.channel_id = c.id
                          AND po.id = p.post_id
                          AND c.social_account_id = :accountId
                          AND p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                          AND coalesce(po.base_content -> 'mediaIds', '[]'::jsonb) = '[]'::jsonb
                          AND NOT EXISTS (
                            SELECT 1 FROM post_variants pv
                            WHERE pv.id = p.variant_id
                              AND coalesce(pv.content -> 'mediaIds', '[]'::jsonb) <> '[]'::jsonb
                          )
                        RETURNING p.post_id
                        """)
                .param("accountId", accountId)
                .query(UUID.class)
                .list();
        postIds.stream().distinct().forEach(postId -> PostStatusRefresher.refresh(jdbcClient, postId));
        return postIds.size();
    }

    private int countWaiting(UUID accountId) {
        if (accountId == null) {
            return 0;
        }
        Integer count = jdbcClient
                .sql(
                        """
                        SELECT count(*) FROM publications p
                        JOIN channels c ON c.id = p.channel_id
                        WHERE c.social_account_id = :accountId
                          AND p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                        """)
                .param("accountId", accountId)
                .query(Integer.class)
                .optional()
                .orElse(0);
        return count == null ? 0 : count;
    }

    @Transactional
    public boolean claimIncidentNotification(UUID accountId, String incidentKey) {
        int updated = jdbcClient
                .sql(
                        """
                        UPDATE social_accounts
                        SET scope_incident_key = :incidentKey,
                            updated_at = now()
                        WHERE id = :accountId
                          AND (scope_incident_key IS NULL OR scope_incident_key <> :incidentKey)
                        """)
                .param("accountId", accountId)
                .param("incidentKey", incidentKey)
                .update();
        return updated > 0;
    }

    @Transactional
    public void clearIncidentNotification(UUID accountId) {
        jdbcClient
                .sql(
                        """
                        UPDATE social_accounts
                        SET scope_incident_key = NULL, updated_at = now()
                        WHERE id = :accountId
                        """)
                .param("accountId", accountId)
                .update();
    }

    @Transactional
    public void markRefreshUncertain(UUID accountId, Instant until) {
        jdbcClient
                .sql(
                        """
                        UPDATE social_accounts
                        SET refresh_uncertain = true,
                            connection_state = 'TEMPORARILY_BLOCKED',
                            blocked_until = :until,
                            updated_at = now()
                        WHERE id = :accountId
                        """)
                .param("accountId", accountId)
                .param("until", until == null ? null : Timestamp.from(until))
                .update();
    }

    private static String[] readScopes(java.sql.Array sqlArray) {
        if (sqlArray == null) {
            return new String[0];
        }
        try {
            Object raw = sqlArray.getArray();
            if (!(raw instanceof Object[] values)) {
                return new String[0];
            }
            String[] scopes = new String[values.length];
            for (int i = 0; i < values.length; i++) {
                scopes[i] = values[i] == null ? "" : values[i].toString();
            }
            return scopes;
        } catch (Exception ex) {
            return new String[0];
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
