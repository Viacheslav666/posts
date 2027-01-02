package ru.posts.persistence.jdbc;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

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

    /** Reason code written on publications cancelled because they waited for permissions too long. */
    public static final String OVERDUE_WAITING_PERMISSIONS_CANCELLED = "overdue_waiting_permissions_cancelled";

    static final String OVERDUE_WAITING_PERMISSIONS_CANCELLED_MESSAGE =
            "Публикация отменена: она ждала восстановления прав ВКонтакте дольше допустимого срока после запланированного времени.";

    /** Default freshness window for overdue publications that waited for permissions. */
    public static final Duration DEFAULT_OVERDUE_WAITING_PERMISSIONS_THRESHOLD = Duration.ofHours(4);

    private final JdbcClient jdbcClient;
    private final Duration overdueWaitingPermissionsThreshold;

    public VkAccountIncidentJdbc(JdbcClient jdbcClient) {
        this(jdbcClient, DEFAULT_OVERDUE_WAITING_PERMISSIONS_THRESHOLD);
    }

    public VkAccountIncidentJdbc(JdbcClient jdbcClient, Duration overdueWaitingPermissionsThreshold) {
        this.jdbcClient = jdbcClient;
        this.overdueWaitingPermissionsThreshold =
                overdueWaitingPermissionsThreshold == null || overdueWaitingPermissionsThreshold.isNegative()
                        ? DEFAULT_OVERDUE_WAITING_PERMISSIONS_THRESHOLD
                        : overdueWaitingPermissionsThreshold;
    }

    public Duration overdueWaitingPermissionsThreshold() {
        return overdueWaitingPermissionsThreshold;
    }

    /** Released and cancelled publication counts of one automatic recovery. */
    public record WaitingPermissionsRecovery(int released, int cancelled) {}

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

    /** Keep raw grant observations distinct from the last usable publishing scopes. */
    public void recordRefresh(
            UUID workspace,
            UUID account,
            int versionBefore,
            int versionAfter,
            String requested,
            String[] returned,
            String[] known,
            String[] lost,
            String outcome,
            boolean confirmed,
            boolean paused) {
        jdbcClient
                .sql(
                        """
            INSERT INTO audit_log(id,workspace_id,action,entity,entity_id,diff)
            VALUES (:id,:workspace,'vk.token.refresh','social_account',:account,
                jsonb_build_object('versionBefore',CAST(:before AS integer),'versionAfter',CAST(:after AS integer),
                    'requested',CAST(:requested AS text),'scopePresent',CAST(:present AS boolean),
                    'returned',CAST(:returned AS text),'lastKnown',CAST(:known AS text),'lost',CAST(:lost AS text),
                    'outcome',CAST(:outcome AS text),'confirmed',CAST(:confirmed AS boolean),'paused',CAST(:paused AS boolean)))
            """)
                .param("id", UUID.randomUUID())
                .param("workspace", workspace)
                .param("account", account)
                .param("before", versionBefore)
                .param("after", versionAfter)
                .param("requested", requested, java.sql.Types.VARCHAR)
                .param("present", returned != null)
                .param("returned", returned == null ? null : String.join(" ", returned), java.sql.Types.VARCHAR)
                .param("known", known == null ? "" : String.join(" ", known))
                .param("lost", lost == null ? "" : String.join(" ", lost))
                .param("outcome", outcome)
                .param("confirmed", confirmed)
                .param("paused", paused)
                .update();
    }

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
        int restored = jdbcClient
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
        if (restored > 0) {
            staggerOverduePublications(accountId);
        }
        return restored;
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
                          AND c.status <> 'disabled' AND c.deleted_at IS NULL AND p.remote_post_id IS NULL
                          AND p.state IN ('pending', 'queued', 'failed_retryable')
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

    /**
     * Automatic recovery (reconnect, refresh that restored {@code wall}) releases future work and
     * work overdue by at most {@link #overdueWaitingPermissionsThreshold}; older waiting work is
     * cancelled with {@link #OVERDUE_WAITING_PERMISSIONS_CANCELLED}. Explicit confirmation may
     * release overdue work of any age. Never rewrite run_at. Scoped to one account.
     */
    @Transactional
    public int resumeWaitingPermissions(UUID accountId, String[] scopes, boolean confirmOverdue) {
        return recoverWaitingPermissions(accountId, scopes, confirmOverdue).released();
    }

    @Transactional
    public WaitingPermissionsRecovery recoverWaitingPermissions(
            UUID accountId, String[] scopes, boolean confirmOverdue) {
        List<String> granted = scopes == null ? List.of() : java.util.Arrays.asList(scopes);
        if (accountId == null || !granted.contains("wall")) {
            return new WaitingPermissionsRecovery(0, 0);
        }
        Instant now = Instant.now();
        Timestamp freshAfter = Timestamp.from(now.minus(overdueWaitingPermissionsThreshold));
        int cancelled = 0;
        if (!confirmOverdue) {
            cancelled =
                    cancelWaitingPermissions(accountId, "AND p.run_at < :freshAfter", Map.of("freshAfter", freshAfter));
        }
        List<ReleasedPublication> released = jdbcClient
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
                          AND c.status = 'active' AND c.deleted_at IS NULL
                          AND p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                          AND (:confirmed OR p.run_at >= :freshAfter)
                          AND (CASE p.error_code
                            WHEN 'missing_scope:photos' THEN :photos
                            WHEN 'missing_scope:video' THEN :video
                            WHEN 'missing_scope:docs' THEN :docs
                            ELSE true END)
                        RETURNING p.post_id, p.run_at
                        """)
                .param("accountId", accountId)
                .param("confirmed", confirmOverdue)
                .param("freshAfter", freshAfter)
                .param("photos", granted.contains("photos"))
                .param("video", granted.contains("video"))
                .param("docs", granted.contains("docs"))
                .query((rs, rowNum) -> new ReleasedPublication(
                        rs.getObject("post_id", UUID.class),
                        rs.getTimestamp("run_at").toInstant()))
                .list();
        released.stream()
                .map(ReleasedPublication::postId)
                .distinct()
                .forEach(postId -> PostStatusRefresher.refresh(jdbcClient, postId));
        boolean releasedOverdue = released.stream().anyMatch(row -> row.runAt().isBefore(now));
        if ((confirmOverdue || releasedOverdue) && !released.isEmpty()) {
            staggerOverduePublications(accountId);
        }
        return new WaitingPermissionsRecovery(released.size(), cancelled);
    }

    /**
     * Standing rule: publications waiting for permissions must not accumulate. Cancels
     * {@code waiting_permissions} rows of one account whose scheduled time is more than the
     * threshold in the past, whether or not the account has recovered. Other accounts are untouched.
     */
    @Transactional
    public int cancelExpiredWaitingPermissions(UUID accountId, Instant now) {
        if (accountId == null) {
            return 0;
        }
        Instant cutoff = (now == null ? Instant.now() : now).minus(overdueWaitingPermissionsThreshold);
        return cancelWaitingPermissions(
                accountId, "AND p.run_at < :freshAfter", Map.of("freshAfter", Timestamp.from(cutoff)));
    }

    /** Accounts that currently own at least one {@code waiting_permissions} publication older than the threshold. */
    public List<UUID> accountsWithExpiredWaitingPermissions(Instant now) {
        Instant cutoff = (now == null ? Instant.now() : now).minus(overdueWaitingPermissionsThreshold);
        return jdbcClient
                .sql(
                        """
                        SELECT DISTINCT c.social_account_id
                        FROM publications p
                        JOIN channels c ON c.id = p.channel_id
                        WHERE p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                          AND p.run_at < :cutoff
                          AND c.social_account_id IS NOT NULL
                        """)
                .param("cutoff", Timestamp.from(cutoff))
                .query(UUID.class)
                .list();
    }

    /**
     * Same publication effect as the user cancel/pause path: state {@code cancelled}, locks cleared.
     * The dispatcher only claims {@code pending}/{@code failed_retryable}, so cancelled rows are never
     * dispatched. Post status is rolled up afterwards.
     */
    private int cancelWaitingPermissions(UUID accountId, String extraCondition, Map<String, ?> params) {
        var spec = jdbcClient
                .sql(
                        """
                        UPDATE publications p
                        SET state = 'cancelled',
                            error_code = :reasonCode,
                            error_message = :reasonMessage,
                            safe_queue_version = p.safe_queue_version + 1,
                            safe_queue_expired_hidden_at = CASE
                                WHEN po.source_type IN ('grabber', 'rss')
                                THEN COALESCE(p.safe_queue_expired_hidden_at, now() + interval '24 hours')
                                ELSE p.safe_queue_expired_hidden_at
                            END,
                            next_attempt_at = NULL,
                            locked_by = NULL,
                            locked_until = NULL
                        FROM channels c, posts po
                        WHERE p.channel_id = c.id
                          AND po.id = p.post_id
                          AND c.social_account_id = :accountId
                          AND p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                        """
                                + extraCondition
                                + "\nRETURNING p.id, p.post_id")
                .param("accountId", accountId)
                .param("reasonCode", OVERDUE_WAITING_PERMISSIONS_CANCELLED)
                .param("reasonMessage", OVERDUE_WAITING_PERMISSIONS_CANCELLED_MESSAGE);
        for (var entry : params.entrySet()) {
            spec = spec.param(entry.getKey(), entry.getValue());
        }
        record CancelledWp(UUID publicationId, UUID postId) {}
        if (safeQueueModeOn(accountId)) {
            lockAccountAndReservationsForWaitingPermissionsCancel(accountId, extraCondition, params);
        }
        List<CancelledWp> cancelled = spec.query((rs, rowNum) ->
                        new CancelledWp(rs.getObject("id", UUID.class), rs.getObject("post_id", UUID.class)))
                .list();
        if (!cancelled.isEmpty()) {
            List<UUID> pubIds = cancelled.stream()
                    .map(CancelledWp::publicationId)
                    .distinct()
                    .toList();
            jdbcClient
                    .sql(
                            """
                            UPDATE vk_grabber_slot_reservations
                            SET state = 'cancelled',
                                in_flight_owner = NULL,
                                in_flight_until = NULL,
                                updated_at = now()
                            WHERE publication_id IN (:ids)
                              AND state IN ('reserved', 'in_flight', 'unknown_outcome')
                            """)
                    .param("ids", pubIds)
                    .update();
            cancelled.stream()
                    .map(CancelledWp::postId)
                    .distinct()
                    .forEach(postId -> PostStatusRefresher.refresh(jdbcClient, postId));
        }
        return cancelled.size();
    }

    /**
     * True when the account has the VK grabber safe queue enabled. Plain read without locking, so
     * mode-OFF accounts keep the pre-queue cancellation path and take no new locks.
     */
    private boolean safeQueueModeOn(UUID accountId) {
        return jdbcClient
                .sql("SELECT coalesce(grabber_safe_queue_enabled, false) FROM social_accounts WHERE id = :id")
                .param("id", accountId)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    /**
     * Safe-queue lock order is {@code social_accounts (FOR UPDATE)} -> {@code
     * vk_grabber_slot_reservations} -> {@code publications}. The publisher and the queue jobs follow
     * it, while this #188 cancellation updates publications first and reservations afterwards. For
     * mode-ON accounts take the account lock first and lock the candidate reservations before the
     * publications UPDATE, so the two orders cannot deadlock. Candidate rows are only locked here;
     * the reservation state change still happens after the publications UPDATE, for the rows it
     * actually cancelled.
     */
    private void lockAccountAndReservationsForWaitingPermissionsCancel(
            UUID accountId, String extraCondition, Map<String, ?> params) {
        jdbcClient
                .sql("SELECT id FROM social_accounts WHERE id = :id FOR UPDATE")
                .param("id", accountId)
                .query(UUID.class)
                .optional();
        var spec = jdbcClient
                .sql(
                        """
                        SELECT r.id
                        FROM vk_grabber_slot_reservations r
                        JOIN publications p ON p.id = r.publication_id
                        JOIN channels c ON c.id = p.channel_id
                        WHERE c.social_account_id = :accountId
                          AND p.state = 'waiting_permissions'
                          AND p.remote_post_id IS NULL
                          AND r.state IN ('reserved', 'in_flight', 'unknown_outcome')
                        """
                                + extraCondition
                                + "\nORDER BY r.id\nFOR UPDATE OF r")
                .param("accountId", accountId);
        for (var entry : params.entrySet()) {
            spec = spec.param(entry.getKey(), entry.getValue());
        }
        spec.query(UUID.class).list();
    }

    private record ReleasedPublication(UUID postId, Instant runAt) {}

    /**
     * After a reconnect or unpause, overdue pending publications for the account are spaced 10 to 20
     * minutes apart so VK does not see a captcha-triggering burst.
     *
     * <p>{@code run_at} is the partition key and part of the primary key referenced by {@code
     * publication_attempts (publication_id, publication_run_at)}. Updating it would abort the OAuth
     * reconnect transaction. Staggering therefore writes only {@code next_attempt_at}: the dispatcher
     * already requires {@code run_at} to be due and honours a future {@code next_attempt_at}.
     */
    @Transactional
    public int staggerOverduePublications(UUID accountId) {
        return staggerOverduePublications(accountId, Instant.now(), ThreadLocalRandom.current());
    }

    @Transactional
    public int staggerOverduePublications(UUID accountId, Instant now, Random random) {
        if (accountId == null) {
            return 0;
        }
        Instant cutoff = now == null ? Instant.now() : now;
        List<PublicationSlot> overdue = jdbcClient
                .sql(
                        """
                        SELECT p.id, p.run_at, p.created_at, p.network,
                               coalesce(po.content_kind, 'post') AS content_kind,
                               coalesce(po.source_type, 'manual') AS source_type
                        FROM publications p
                        JOIN channels c ON c.id = p.channel_id
                        JOIN posts po ON po.id = p.post_id
                        WHERE c.social_account_id = :accountId
                          AND p.state IN ('pending', 'queued', 'failed_retryable')
                          AND p.remote_post_id IS NULL
                          AND p.run_at < :cutoff
                        ORDER BY p.run_at, p.id
                        """)
                .param("accountId", accountId)
                .param("cutoff", Timestamp.from(cutoff))
                .query((rs, rowNum) -> new PublicationSlot(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("run_at").toInstant(),
                        rs.getTimestamp("created_at") == null
                                ? null
                                : rs.getTimestamp("created_at").toInstant(),
                        VkGrabberQueueConfig.isGrabberVkWall(
                                rs.getString("network"), rs.getString("content_kind"), rs.getString("source_type"))))
                .list();
        if (overdue.isEmpty()) {
            return 0;
        }
        VkGrabberQueueJdbc safeQueue = new VkGrabberQueueJdbc(jdbcClient);
        var accountSettings = safeQueue.loadAccountSettings(accountId);
        boolean safeQueueEnabled =
                accountSettings.map(VkGrabberQueueJdbc.AccountSettings::enabled).orElse(false);
        Instant safeQueueEnabledAt = accountSettings
                .map(VkGrabberQueueJdbc.AccountSettings::enabledAt)
                .orElse(null);
        List<PublicationSlot> legacySlots = new java.util.ArrayList<>();
        List<VkGrabberQueueJdbc.DeliveryRef> safeQueueRefs = new java.util.ArrayList<>();
        for (PublicationSlot slot : overdue) {
            boolean postEnable = safeQueueEnabled
                    && safeQueueEnabledAt != null
                    && slot.createdAt() != null
                    && !slot.createdAt().isBefore(safeQueueEnabledAt);
            if (postEnable && slot.grabberVkWall()) {
                safeQueueRefs.add(new VkGrabberQueueJdbc.DeliveryRef(slot.id(), slot.runAt(), cutoff));
            } else {
                legacySlots.add(slot);
            }
        }
        int total = 0;
        if (!safeQueueRefs.isEmpty()) {
            total += safeQueue.replanAccountDeliveries(
                    accountId, safeQueueRefs, cutoff, VkGrabberQueueConfig.REASON_WAITING_SLOT, cutoff, random);
        }
        if (!legacySlots.isEmpty()) {
            List<Instant> slots = OverduePublicationSchedule.slots(legacySlots.size(), cutoff, random);
            for (int i = 0; i < legacySlots.size(); i++) {
                Instant slot = slots.get(i);
                jdbcClient
                        .sql(
                                """
                                UPDATE publications
                                SET next_attempt_at = :slot
                                WHERE id = :id
                                  AND run_at = :runAt
                                """)
                        .param("slot", Timestamp.from(slot))
                        .param("id", legacySlots.get(i).id())
                        .param("runAt", Timestamp.from(legacySlots.get(i).runAt()))
                        .update();
            }
            total += legacySlots.size();
        }
        return total;
    }

    /**
     * A late denial must not invalidate a new grant or a different channel binding.
     * Keep channel membership intact. The account publish gate also covers new publications.
     */
    @Transactional
    public int markAccountMissingRequiredScopes(UUID channelId, UUID accountId, Integer tokenVersion, String reason) {
        if (channelId == null || accountId == null || tokenVersion == null) {
            return 0;
        }
        int changed = jdbcClient
                .sql(
                        """
                        UPDATE social_accounts a
                        SET connection_state = 'MISSING_REQUIRED_SCOPES',
                            publishing_paused = true,
                            connection_reason = :reason,
                            updated_at = now()
                        WHERE a.id = :accountId AND a.token_version = :version
                          AND NOT a.publishing_paused
                          AND EXISTS (SELECT 1 FROM channels c WHERE c.id = :channelId
                              AND c.social_account_id = a.id AND c.deleted_at IS NULL AND c.network = 'vk')
                        """)
                .param("channelId", channelId)
                .param("accountId", accountId)
                .param("version", tokenVersion)
                .param("reason", truncate(reason, 500))
                .update();
        if (changed > 0) {
            parkWaitingPermissions(accountId, "missing_required_scopes", reason);
        }
        return changed;
    }

    private record PublicationSlot(UUID id, Instant runAt, Instant createdAt, boolean grabberVkWall) {}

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
