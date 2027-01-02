package ru.posts.persistence.vkqueue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.jdbc.PostStatusRefresher;

/**
 * PostgreSQL-authoritative reservation store and hard pre-send guard for VK grabber wall posts.
 *
 * <p>Locking order is always: {@code social_accounts (FOR UPDATE)} -> {@code
 * vk_grabber_slot_reservations} -> {@code publications}. Transactions are short and never span
 * external HTTP calls. {@code publications.run_at} is never modified.
 */
public class VkGrabberQueueJdbc {

    private final JdbcClient jdbc;

    public VkGrabberQueueJdbc(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public record AccountSettings(
            UUID accountId,
            boolean enabled,
            Instant enabledAt,
            int dailyLimit,
            String timezone,
            Instant publishPausedUntil,
            String publishPauseReason) {
        public ZoneId zoneId() {
            return VkGrabberQueueConfig.resolveZoneId(timezone);
        }
    }

    public record DeliveryRef(UUID publicationId, Instant publicationRunAt, Instant earliestAt) {}

    public record ReservationResult(boolean modeEnabled, List<VkGrabberSlotPlanner.PlannedSlot> planned) {}

    public record BootstrapResult(int seededHistory, int reservedDeliveries) {}

    public record UnknownOutcomeCandidate(
            UUID reservationId,
            UUID socialAccountId,
            UUID publicationId,
            Instant publicationRunAt,
            UUID workspaceId,
            UUID postId,
            UUID channelId,
            String externalChannelId,
            String idempotencyKey,
            String contentText,
            String optionsJson,
            Instant unknownSince) {}

    public enum PermitOutcome {
        /** Account has grabber_safe_queue_enabled = false; proceed with legacy behaviour. */
        BYPASS_MODE_OFF,
        /** Slot granted and transitioned to in_flight; caller must record outcome after VK call. */
        GRANTED,
        /** Must wait until deferUntil (gap, daily cap, slot time, pause, or in-flight busy). */
        DEFER,
        /** Delivery was cancelled, already published, or plan version changed; exit without VK call. */
        STALE,
        /** Grabber freshness TTL elapsed; delivery has been cancelled with grabber_expired. */
        EXPIRED
    }

    public record SendPermit(
            PermitOutcome outcome, UUID reservationId, long planVersion, Instant deferUntil, String reasonCode) {

        public static SendPermit bypassModeOff() {
            return new SendPermit(PermitOutcome.BYPASS_MODE_OFF, null, 0L, null, null);
        }

        public static SendPermit granted(UUID reservationId, long planVersion) {
            return new SendPermit(PermitOutcome.GRANTED, reservationId, planVersion, null, null);
        }

        public static SendPermit defer(Instant until, String reasonCode) {
            return new SendPermit(PermitOutcome.DEFER, null, 0L, until, reasonCode);
        }

        public static SendPermit stale(String reasonCode) {
            return new SendPermit(PermitOutcome.STALE, null, 0L, null, reasonCode);
        }

        public static SendPermit expired() {
            return new SendPermit(PermitOutcome.EXPIRED, null, 0L, null, VkGrabberQueueConfig.ERROR_GRABBER_EXPIRED);
        }
    }

    /** Cheap read-only flag check (no FOR UPDATE). */
    public boolean isModeEnabled(UUID accountId) {
        if (accountId == null) {
            return false;
        }
        return jdbc.sql("SELECT grabber_safe_queue_enabled FROM social_accounts WHERE id = :id")
                .param("id", accountId)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    public Optional<AccountSettings> loadAccountSettings(UUID accountId) {
        if (accountId == null) {
            return Optional.empty();
        }
        return jdbc.sql(
                        """
                        SELECT id, grabber_safe_queue_enabled, grabber_safe_queue_enabled_at,
                               grabber_daily_limit, timezone,
                               publish_paused_until, publish_pause_reason
                        FROM social_accounts
                        WHERE id = :id
                        """)
                .param("id", accountId)
                .query((rs, rowNum) -> mapSettings(rs))
                .optional();
    }

    @Transactional
    public void updateAccountSettings(UUID accountId, boolean enabled, int dailyLimit, String timezone) {
        updateAccountSettings(accountId, enabled, dailyLimit, timezone, enabled ? Instant.now() : null);
    }

    @Transactional
    public void updateAccountSettings(
            UUID accountId, boolean enabled, int dailyLimit, String timezone, Instant enabledAt) {
        Objects.requireNonNull(accountId, "accountId");
        int clamped = Math.max(
                VkGrabberQueueConfig.MIN_DAILY_LIMIT, Math.min(VkGrabberQueueConfig.MAX_DAILY_LIMIT, dailyLimit));
        String tz = timezone == null || timezone.isBlank() ? VkGrabberQueueConfig.DEFAULT_TIMEZONE : timezone.trim();
        Timestamp enabledAtTs = enabled ? Timestamp.from(enabledAt == null ? Instant.now() : enabledAt) : null;
        jdbc.sql(
                        """
                        UPDATE social_accounts
                        SET grabber_safe_queue_enabled = :enabled,
                            grabber_safe_queue_enabled_at = CASE
                                WHEN :enabled = false THEN NULL
                                WHEN grabber_safe_queue_enabled = true AND grabber_safe_queue_enabled_at IS NOT NULL
                                    THEN grabber_safe_queue_enabled_at
                                ELSE :enabledAt
                            END,
                            grabber_daily_limit = :limit,
                            timezone = :tz,
                            updated_at = now()
                        WHERE id = :id
                        """)
                .param("enabled", enabled)
                .param("enabledAt", enabledAtTs)
                .param("limit", clamped)
                .param("tz", tz)
                .param("id", accountId)
                .update();
    }

    /**
     * Enables safe-queue mode for an account at {@code now}. Pre-existing deliveries created before
     * {@code grabber_safe_queue_enabled_at} are left completely untouched (no reservation, no
     * {@code next_attempt_at} shift, no freshness cancellation); only post-enable grabber VK wall
     * deliveries enter the 180-300s queue.
     */
    @Transactional
    public BootstrapResult enableSafeQueueMode(
            UUID accountId, int dailyLimit, String timezone, Instant now, Random random) {
        Objects.requireNonNull(accountId, "accountId");
        Instant clockNow = now == null ? Instant.now() : now;
        Random rng = random == null ? ThreadLocalRandom.current() : random;
        updateAccountSettings(accountId, true, dailyLimit, timezone, clockNow);
        Optional<AccountSettings> locked = lockAccount(accountId);
        if (locked.isEmpty() || !locked.get().enabled()) {
            return new BootstrapResult(0, 0);
        }
        return bootstrapEnabledAccountLocked(locked.get(), clockNow, rng);
    }

    /**
     * Idempotent bootstrap / self-heal for a single enabled account: seeds 24h sliding-window
     * history from already-succeeded grabber VK wall publications and reserves any unreserved
     * pending/queued/retryable grabber VK wall deliveries.
     */
    @Transactional
    public BootstrapResult bootstrapEnabledAccount(UUID accountId, Instant now, Random random) {
        if (accountId == null || !isModeEnabled(accountId)) {
            return new BootstrapResult(0, 0);
        }
        Instant clockNow = now == null ? Instant.now() : now;
        Random rng = random == null ? ThreadLocalRandom.current() : random;
        Optional<AccountSettings> locked = lockAccount(accountId);
        if (locked.isEmpty() || !locked.get().enabled()) {
            return new BootstrapResult(0, 0);
        }
        return bootstrapEnabledAccountLocked(locked.get(), clockNow, rng);
    }

    /**
     * Idempotent self-heal across all accounts with {@code grabber_safe_queue_enabled = true}.
     * Called by the periodic maintenance sweep so accounts enabled directly in DB also get
     * history seeding and reservations.
     */
    @Transactional
    public BootstrapResult bootstrapAllEnabledAccounts(Instant now, Random random) {
        Instant clockNow = now == null ? Instant.now() : now;
        Random rng = random == null ? ThreadLocalRandom.current() : random;
        List<UUID> accountIds = jdbc.sql(
                        """
                        SELECT id
                        FROM social_accounts
                        WHERE grabber_safe_queue_enabled = true
                        ORDER BY id ASC
                        """)
                .query(UUID.class)
                .list();
        int totalSeeded = 0;
        int totalReserved = 0;
        for (UUID accountId : accountIds) {
            Optional<AccountSettings> locked = lockAccount(accountId);
            if (locked.isPresent() && locked.get().enabled()) {
                BootstrapResult res = bootstrapEnabledAccountLocked(locked.get(), clockNow, rng);
                totalSeeded += res.seededHistory();
                totalReserved += res.reservedDeliveries();
            }
        }
        return new BootstrapResult(totalSeeded, totalReserved);
    }

    private BootstrapResult bootstrapEnabledAccountLocked(AccountSettings settings, Instant clockNow, Random rng) {
        UUID accountId = settings.accountId();
        Instant enabledAt = ensureEnabledAtLocked(settings, clockNow);

        // Self-heal ONLY post-enable grabber VK wall deliveries (p.created_at >= enabledAt)
        // that lack an active reservation. Pre-existing deliveries are never touched.
        List<UnreservedPubRow> unreserved = jdbc.sql(
                        """
                        SELECT p.id, p.run_at, p.post_id, p.created_at,
                               COALESCE(p.next_attempt_at, p.run_at) AS earliest_at
                        FROM publications p
                        JOIN posts po ON po.id = p.post_id
                        JOIN channels c ON c.id = p.channel_id
                        WHERE c.social_account_id = :accountId
                          AND p.network = 'vk'
                          AND coalesce(po.content_kind, 'post') <> 'story'
                          AND po.source_type IN ('grabber', 'rss')
                          AND p.state IN ('pending', 'queued', 'failed_retryable')
                          AND p.remote_post_id IS NULL
                          AND p.created_at >= :enabledAt
                          AND NOT EXISTS (
                              SELECT 1 FROM vk_grabber_slot_reservations r
                              WHERE r.publication_id = p.id
                                AND r.state IN ('reserved', 'in_flight', 'unknown_outcome')
                          )
                        ORDER BY COALESCE(p.next_attempt_at, p.run_at) ASC, p.id ASC
                        """)
                .param("accountId", accountId)
                .param("enabledAt", Timestamp.from(enabledAt))
                .query((rs, rowNum) -> new UnreservedPubRow(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("run_at").toInstant(),
                        rs.getObject("post_id", UUID.class),
                        rs.getTimestamp("created_at") == null
                                ? clockNow
                                : rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("earliest_at").toInstant()))
                .list();

        if (unreserved.isEmpty()) {
            return new BootstrapResult(0, 0);
        }

        ZoneId zone = settings.zoneId();
        VkGrabberSlotPlanner.AccountHistory history =
                loadAccountHistory(accountId, settings.publishPausedUntil(), zone, clockNow);
        List<VkGrabberSlotPlanner.SlotRequest> reqs = unreserved.stream()
                .map(u -> new VkGrabberSlotPlanner.SlotRequest(
                        u.id(), u.runAt(), u.earliestAt().isAfter(clockNow) ? u.earliestAt() : clockNow))
                .toList();
        List<VkGrabberSlotPlanner.PlannedSlot> planned =
                VkGrabberSlotPlanner.planBatch(history, reqs, clockNow, settings.dailyLimit(), zone, rng);

        Map<UUID, UnreservedPubRow> byPubId = new HashMap<>(unreserved.size());
        for (UnreservedPubRow u : unreserved) {
            byPubId.put(u.id(), u);
        }
        Map<UUID, Duration> ttlByPostId = resolveRuleFreshnessTtls(
                unreserved.stream().map(UnreservedPubRow::postId).distinct().toList());

        int reserved = 0;
        for (VkGrabberSlotPlanner.PlannedSlot slot : planned) {
            UnreservedPubRow meta = byPubId.get(slot.publicationId());
            Instant queuedAt = meta == null ? clockNow : meta.createdAt();
            Duration ttl = meta == null
                    ? VkGrabberQueueConfig.DEFAULT_FRESHNESS
                    : ttlByPostId.getOrDefault(meta.postId(), VkGrabberQueueConfig.DEFAULT_FRESHNESS);
            Instant expiresAt = queuedAt.plus(ttl);
            int inserted = jdbc.sql(
                            """
                            INSERT INTO vk_grabber_slot_reservations (
                                id, social_account_id, publication_id, publication_run_at,
                                slot_at, plan_version, shift_reason, state, queued_at, expires_at,
                                created_at, updated_at
                            ) VALUES (
                                :id, :accountId, :pubId, :pubRunAt,
                                :slotAt, 1, :reason, 'reserved', :queuedAt, :expiresAt,
                                :now, :now
                            )
                            ON CONFLICT (publication_id)
                                WHERE state IN ('reserved', 'in_flight', 'unknown_outcome')
                            DO NOTHING
                            """)
                    .param("id", UuidV7.generate())
                    .param("accountId", accountId)
                    .param("pubId", slot.publicationId())
                    .param("pubRunAt", Timestamp.from(slot.publicationRunAt()))
                    .param("slotAt", Timestamp.from(slot.slotAt()))
                    .param("reason", slot.shiftReason())
                    .param("queuedAt", Timestamp.from(queuedAt))
                    .param("expiresAt", Timestamp.from(expiresAt))
                    .param("now", Timestamp.from(clockNow))
                    .update();
            if (inserted > 0) {
                jdbc.sql(
                                """
                                UPDATE publications
                                SET safe_queue_slot_at = :slotAt,
                                    next_attempt_at = GREATEST(coalesce(next_attempt_at, run_at), :slotAt),
                                    safe_queue_version = safe_queue_version + 1,
                                    safe_queue_shift_reason = :reason
                                WHERE id = :pubId AND run_at = :pubRunAt
                                  AND state NOT IN ('succeeded', 'cancelled', 'failed_permanent')
                                """)
                        .param("slotAt", Timestamp.from(slot.slotAt()))
                        .param("reason", slot.shiftReason())
                        .param("pubId", slot.publicationId())
                        .param("pubRunAt", Timestamp.from(slot.publicationRunAt()))
                        .update();
                reserved++;
            }
        }
        return new BootstrapResult(0, reserved);
    }

    /**
     * Atomically reserves slots for a batch of VK grabber deliveries belonging to one account.
     *
     * <p>When {@code grabber_safe_queue_enabled} is {@code false}, returns immediately with {@code
     * modeEnabled = false} and leaves every table untouched.
     */
    @Transactional
    public ReservationResult reserveBatch(
            UUID accountId, List<DeliveryRef> deliveries, Duration freshnessTtl, Instant now, Random random) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(deliveries, "deliveries");
        Instant clockNow = now == null ? Instant.now() : now;
        Duration ttl = freshnessTtl == null ? VkGrabberQueueConfig.DEFAULT_FRESHNESS : freshnessTtl;
        Random rng = random == null ? ThreadLocalRandom.current() : random;

        if (!isModeEnabled(accountId)) {
            return new ReservationResult(false, List.of());
        }
        Optional<AccountSettings> locked = lockAccount(accountId);
        if (locked.isEmpty() || !locked.get().enabled()) {
            return new ReservationResult(false, List.of());
        }
        if (deliveries.isEmpty()) {
            return new ReservationResult(true, List.of());
        }
        AccountSettings settings = locked.get();

        // Filter out deliveries that already hold an active reservation (double-click / concurrent worker safe).
        List<UUID> pubIds =
                deliveries.stream().map(DeliveryRef::publicationId).distinct().toList();
        Set<UUID> alreadyReserved = new HashSet<>(jdbc.sql(
                        """
                        SELECT publication_id
                        FROM vk_grabber_slot_reservations
                        WHERE publication_id IN (:ids)
                          AND state IN ('reserved', 'in_flight', 'unknown_outcome')
                        """)
                .param("ids", pubIds)
                .query(UUID.class)
                .list());

        List<VkGrabberSlotPlanner.SlotRequest> toPlan = new ArrayList<>();
        for (DeliveryRef ref : deliveries) {
            if (!alreadyReserved.contains(ref.publicationId())) {
                Instant earliest = ref.earliestAt() == null ? clockNow : ref.earliestAt();
                toPlan.add(new VkGrabberSlotPlanner.SlotRequest(ref.publicationId(), ref.publicationRunAt(), earliest));
            }
        }
        if (toPlan.isEmpty()) {
            return new ReservationResult(true, List.of());
        }

        ensureEnabledAtLocked(settings, clockNow);
        ZoneId zone = settings.zoneId();
        VkGrabberSlotPlanner.AccountHistory history =
                loadAccountHistory(accountId, settings.publishPausedUntil(), zone, clockNow);
        List<VkGrabberSlotPlanner.PlannedSlot> planned =
                VkGrabberSlotPlanner.planBatch(history, toPlan, clockNow, settings.dailyLimit(), zone, rng);

        Instant expiresAt = clockNow.plus(ttl);
        List<VkGrabberSlotPlanner.PlannedSlot> persisted = new ArrayList<>(planned.size());
        for (VkGrabberSlotPlanner.PlannedSlot slot : planned) {
            UUID resId = UuidV7.generate();
            int inserted = jdbc.sql(
                            """
                            INSERT INTO vk_grabber_slot_reservations (
                                id, social_account_id, publication_id, publication_run_at,
                                slot_at, plan_version, shift_reason, state, queued_at, expires_at,
                                created_at, updated_at
                            ) VALUES (
                                :id, :accountId, :pubId, :pubRunAt,
                                :slotAt, 1, :reason, 'reserved', :queuedAt, :expiresAt,
                                :now, :now
                            )
                            ON CONFLICT (publication_id)
                                WHERE state IN ('reserved', 'in_flight', 'unknown_outcome')
                            DO NOTHING
                            """)
                    .param("id", resId)
                    .param("accountId", accountId)
                    .param("pubId", slot.publicationId())
                    .param("pubRunAt", Timestamp.from(slot.publicationRunAt()))
                    .param("slotAt", Timestamp.from(slot.slotAt()))
                    .param("reason", slot.shiftReason())
                    .param("queuedAt", Timestamp.from(clockNow))
                    .param("expiresAt", Timestamp.from(expiresAt))
                    .param("now", Timestamp.from(clockNow))
                    .update();
            if (inserted > 0) {
                jdbc.sql(
                                """
                                UPDATE publications
                                SET safe_queue_slot_at = :slotAt,
                                    next_attempt_at = GREATEST(coalesce(next_attempt_at, run_at), :slotAt),
                                    safe_queue_version = safe_queue_version + 1,
                                    safe_queue_shift_reason = :reason
                                WHERE id = :pubId AND run_at = :pubRunAt
                                """)
                        .param("slotAt", Timestamp.from(slot.slotAt()))
                        .param("reason", slot.shiftReason())
                        .param("pubId", slot.publicationId())
                        .param("pubRunAt", Timestamp.from(slot.publicationRunAt()))
                        .update();
                persisted.add(slot);
            }
        }
        return new ReservationResult(true, persisted);
    }

    /**
     * Mandatory hard pre-send check executed right before the external VK call (after media upload).
     * Runs in a single short transaction under the per-account lock.
     */
    @Transactional
    public SendPermit tryAcquireSendPermit(
            UUID accountId,
            UUID publicationId,
            Instant publicationRunAt,
            long expectedVersion,
            String ownerId,
            Duration lockTtl,
            Instant now,
            Random random) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(publicationId, "publicationId");
        Objects.requireNonNull(publicationRunAt, "publicationRunAt");
        Instant clockNow = now == null ? Instant.now() : now;
        Duration ttl = lockTtl == null ? Duration.ofMinutes(3) : lockTtl;
        Random rng = random == null ? ThreadLocalRandom.current() : random;

        if (!isModeEnabled(accountId)) {
            return SendPermit.bypassModeOff();
        }
        Optional<AccountSettings> locked = lockAccount(accountId);
        if (locked.isEmpty() || !locked.get().enabled()) {
            return SendPermit.bypassModeOff();
        }
        AccountSettings settings = locked.get();

        // 1. Re-read publication row to reject cancelled/already-sent/stale workers.
        Optional<PubRow> pubOpt = jdbc.sql(
                        """
                        SELECT state, safe_queue_version, remote_post_id, post_id, created_at
                        FROM publications
                        WHERE id = :id AND run_at = :runAt
                        """)
                .param("id", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .query((rs, rowNum) -> new PubRow(
                        rs.getString("state"),
                        rs.getLong("safe_queue_version"),
                        rs.getString("remote_post_id"),
                        rs.getObject("post_id", UUID.class),
                        rs.getTimestamp("created_at") == null
                                ? null
                                : rs.getTimestamp("created_at").toInstant()))
                .optional();
        if (pubOpt.isEmpty()) {
            return SendPermit.stale("publication_missing");
        }
        PubRow pub = pubOpt.get();
        if ("cancelled".equals(pub.state())
                || "succeeded".equals(pub.state())
                || "failed_permanent".equals(pub.state())
                || (pub.remotePostId() != null && !pub.remotePostId().isBlank())) {
            return SendPermit.stale("publication_" + pub.state());
        }
        if (pub.safeQueueVersion() != expectedVersion) {
            return SendPermit.stale("version_mismatch");
        }

        // 2. Check active reservation for this delivery.
        Optional<ReservationRow> resOpt = jdbc.sql(
                        """
                        SELECT id, slot_at, plan_version, state, expires_at
                        FROM vk_grabber_slot_reservations
                        WHERE publication_id = :pubId
                          AND state IN ('reserved', 'in_flight', 'unknown_outcome')
                        """)
                .param("pubId", publicationId)
                .query((rs, rowNum) -> new ReservationRow(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("slot_at").toInstant(),
                        rs.getLong("plan_version"),
                        rs.getString("state"),
                        rs.getTimestamp("expires_at") == null
                                ? null
                                : rs.getTimestamp("expires_at").toInstant()))
                .optional();

        if (resOpt.isPresent() && "unknown_outcome".equals(resOpt.get().state())) {
            // Must reconcile first; never blindly resend an unknown-outcome attempt.
            return SendPermit.defer(clockNow.plusSeconds(60), VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME);
        }

        // 2b. Pre-existing grabber delivery created before safe-queue mode was enabled for this
        //     account bypasses the 180-300s queue, freshness expiry, and daily cap (behaves like
        //     mode OFF), while still counting toward the dual-window limit once published.
        Instant enabledAt = ensureEnabledAtLocked(settings, clockNow);
        if (resOpt.isEmpty() && pub.createdAt() != null && pub.createdAt().isBefore(enabledAt)) {
            return SendPermit.bypassModeOff();
        }

        // 3. Check grabber freshness expiry (per-rule TTL, default PT24H).
        Instant queuedAt = pub.createdAt() == null ? clockNow : pub.createdAt();
        Instant effectiveExpiresAt = resOpt.isPresent() && resOpt.get().expiresAt() != null
                ? resOpt.get().expiresAt()
                : (pub.createdAt() == null ? null : queuedAt.plus(resolveRuleFreshnessTtl(pub.postId())));
        if (effectiveExpiresAt != null && !clockNow.isBefore(effectiveExpiresAt)) {
            expireSingleReservation(
                    resOpt.map(ReservationRow::id).orElse(null),
                    publicationId,
                    publicationRunAt,
                    pub.postId(),
                    clockNow,
                    true);
            return SendPermit.expired();
        }

        // 4. Check account pause (VK errors 9/14/29).
        if (settings.publishPausedUntil() != null
                && settings.publishPausedUntil().isAfter(clockNow)) {
            resOpt.ifPresent(r -> shiftReservation(
                    r.id(),
                    publicationId,
                    publicationRunAt,
                    settings.publishPausedUntil(),
                    VkGrabberQueueConfig.REASON_ACCOUNT_PAUSED,
                    clockNow));
            return SendPermit.defer(settings.publishPausedUntil(), VkGrabberQueueConfig.REASON_ACCOUNT_PAUSED);
        }

        // 5. Check single in-flight send per account.
        Optional<InFlightRow> activeInFlight = jdbc.sql(
                        """
                        SELECT id, publication_id, in_flight_until
                        FROM vk_grabber_slot_reservations
                        WHERE social_account_id = :accountId
                          AND state = 'in_flight'
                        """)
                .param("accountId", accountId)
                .query((rs, rowNum) -> new InFlightRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("publication_id", UUID.class),
                        rs.getTimestamp("in_flight_until") == null
                                ? null
                                : rs.getTimestamp("in_flight_until").toInstant()))
                .optional();
        if (activeInFlight.isPresent()) {
            InFlightRow row = activeInFlight.get();
            if (row.inFlightUntil() != null && row.inFlightUntil().isAfter(clockNow)) {
                Instant waitUntil = row.inFlightUntil().plusSeconds(5);
                return SendPermit.defer(waitUntil, VkGrabberQueueConfig.REASON_IN_FLIGHT_BUSY);
            }
            // Expired in-flight lock with unknown outcome: transition to unknown_outcome (holds slot!).
            jdbc.sql(
                            """
                            UPDATE vk_grabber_slot_reservations
                            SET state = 'unknown_outcome',
                                actual_sent_at = COALESCE(actual_sent_at, in_flight_until, :now),
                                in_flight_owner = NULL,
                                in_flight_until = NULL,
                                updated_at = :now
                            WHERE id = :id AND state = 'in_flight'
                            """)
                    .param("id", row.id())
                    .param("now", Timestamp.from(clockNow))
                    .update();
            if (row.publicationId().equals(publicationId)) {
                return SendPermit.defer(clockNow.plusSeconds(60), VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME);
            }
        }

        // 5b. No active reservation (pre-existing delivery, restored from waiting_permissions,
        //     or retry after recordSendRefused): plan a proper random-gap slot under the account
        //     lock instead of bypassing the 180-300s planner.
        ZoneId zone = settings.zoneId();
        if (resOpt.isEmpty()) {
            VkGrabberSlotPlanner.AccountHistory history =
                    loadAccountHistory(accountId, settings.publishPausedUntil(), zone, clockNow);
            List<VkGrabberSlotPlanner.PlannedSlot> planned = VkGrabberSlotPlanner.planBatch(
                    history,
                    List.of(new VkGrabberSlotPlanner.SlotRequest(publicationId, publicationRunAt, clockNow)),
                    clockNow,
                    settings.dailyLimit(),
                    zone,
                    rng);
            VkGrabberSlotPlanner.PlannedSlot slot = planned.getFirst();
            UUID newResId = UuidV7.generate();
            Instant newExpiresAt = effectiveExpiresAt != null
                    ? effectiveExpiresAt
                    : queuedAt.plus(resolveRuleFreshnessTtl(pub.postId()));
            String reason = slot.shiftReason() != null ? slot.shiftReason() : VkGrabberQueueConfig.REASON_WAITING_SLOT;
            int inserted = jdbc.sql(
                            """
                            INSERT INTO vk_grabber_slot_reservations (
                                id, social_account_id, publication_id, publication_run_at,
                                slot_at, plan_version, shift_reason, state, queued_at, expires_at,
                                created_at, updated_at
                            ) VALUES (
                                :id, :accountId, :pubId, :pubRunAt,
                                :slotAt, 1, :reason, 'reserved', :queuedAt, :expiresAt,
                                :now, :now
                            )
                            ON CONFLICT (publication_id)
                                WHERE state IN ('reserved', 'in_flight', 'unknown_outcome')
                            DO NOTHING
                            """)
                    .param("id", newResId)
                    .param("accountId", accountId)
                    .param("pubId", publicationId)
                    .param("pubRunAt", Timestamp.from(publicationRunAt))
                    .param("slotAt", Timestamp.from(slot.slotAt()))
                    .param("reason", reason)
                    .param("queuedAt", Timestamp.from(queuedAt))
                    .param("expiresAt", Timestamp.from(newExpiresAt))
                    .param("now", Timestamp.from(clockNow))
                    .update();
            if (inserted == 0) {
                return SendPermit.defer(clockNow.plusSeconds(5), VkGrabberQueueConfig.REASON_WAITING_SLOT);
            }
            if (slot.slotAt().isAfter(clockNow)) {
                jdbc.sql(
                                """
                                UPDATE publications
                                SET safe_queue_slot_at = :slotAt,
                                    next_attempt_at = GREATEST(coalesce(next_attempt_at, run_at), :slotAt),
                                    safe_queue_version = safe_queue_version + 1,
                                    safe_queue_shift_reason = :reason
                                WHERE id = :pubId AND run_at = :pubRunAt
                                  AND state NOT IN ('succeeded', 'cancelled', 'failed_permanent')
                                """)
                        .param("slotAt", Timestamp.from(slot.slotAt()))
                        .param("reason", reason)
                        .param("pubId", publicationId)
                        .param("pubRunAt", Timestamp.from(publicationRunAt))
                        .update();
                return SendPermit.defer(slot.slotAt(), reason);
            }
            jdbc.sql(
                            """
                            UPDATE publications
                            SET safe_queue_slot_at = :slotAt,
                                safe_queue_shift_reason = :reason
                            WHERE id = :pubId AND run_at = :pubRunAt
                            """)
                    .param("slotAt", Timestamp.from(slot.slotAt()))
                    .param("reason", reason)
                    .param("pubId", publicationId)
                    .param("pubRunAt", Timestamp.from(publicationRunAt))
                    .update();
            resOpt = Optional.of(new ReservationRow(newResId, slot.slotAt(), 1L, "reserved", newExpiresAt));
        }

        // 6. Check hard 180s minimum gap since last actual send or unknown-outcome attempt.
        Instant lastActualOrUnknown = loadLastActualOrUnknown(accountId);
        List<Instant> consumedWindow = loadConsumedWindowTimestamps(accountId, zone, clockNow);
        if (lastActualOrUnknown != null
                && clockNow.isBefore(lastActualOrUnknown.plusSeconds(VkGrabberQueueConfig.MIN_GAP_SECONDS))) {
            Instant nextSlot = VkGrabberSlotPlanner.nextSlotAfterActual(
                    lastActualOrUnknown, consumedWindow, settings.dailyLimit(), zone, rng);
            ReservationRow current = resOpt.get();
            shiftReservation(
                    current.id(),
                    publicationId,
                    publicationRunAt,
                    nextSlot,
                    VkGrabberQueueConfig.REASON_GAP_WAIT,
                    clockNow);
            return SendPermit.defer(nextSlot, VkGrabberQueueConfig.REASON_GAP_WAIT);
        }

        // 7. Check reserved slot time (do not send before planned slot).
        if (clockNow.isBefore(resOpt.get().slotAt())) {
            return SendPermit.defer(resOpt.get().slotAt(), VkGrabberQueueConfig.REASON_WAITING_SLOT);
        }

        // 8. Check dual daily cap: sliding 24h (now - 24h, now] AND calendar day [00:00, 24:00) in account TZ.
        Instant nextAvailable =
                VkGrabberSlotPlanner.satisfyDualCap(consumedWindow, clockNow, settings.dailyLimit(), zone);
        if (nextAvailable.isAfter(clockNow)) {
            if (lastActualOrUnknown != null) {
                Instant minGapAt = lastActualOrUnknown.plusSeconds(VkGrabberQueueConfig.MIN_GAP_SECONDS);
                if (nextAvailable.isBefore(minGapAt)) {
                    nextAvailable = minGapAt;
                }
            }
            Instant finalNext = nextAvailable;
            shiftReservation(
                    resOpt.get().id(),
                    publicationId,
                    publicationRunAt,
                    finalNext,
                    VkGrabberQueueConfig.REASON_DAILY_CAP,
                    clockNow);
            return SendPermit.defer(finalNext, VkGrabberQueueConfig.REASON_DAILY_CAP);
        }

        // 9. Conditionally transition reserved -> in_flight and re-verify publication state.
        Instant lockedUntil = clockNow.plus(ttl);
        ReservationRow reservedRow = resOpt.get();
        UUID reservationId = reservedRow.id();
        long newPlanVersion = reservedRow.planVersion() + 1;
        int transitioned = jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'in_flight',
                            in_flight_owner = :owner,
                            in_flight_until = :until,
                            plan_version = :ver,
                            updated_at = :now
                        WHERE id = :id
                          AND state = 'reserved'
                          AND EXISTS (
                              SELECT 1 FROM publications p
                              WHERE p.id = :pubId
                                AND p.run_at = :pubRunAt
                                AND p.state NOT IN ('succeeded', 'cancelled', 'failed_permanent')
                                AND p.safe_queue_version = :expectedVer
                          )
                        """)
                .param("owner", ownerId == null ? "publisher" : ownerId)
                .param("until", Timestamp.from(lockedUntil))
                .param("ver", newPlanVersion)
                .param("now", Timestamp.from(clockNow))
                .param("id", reservationId)
                .param("pubId", publicationId)
                .param("pubRunAt", Timestamp.from(publicationRunAt))
                .param("expectedVer", expectedVersion)
                .update();
        if (transitioned == 0) {
            return SendPermit.stale("reservation_state_changed");
        }

        return SendPermit.granted(reservationId, newPlanVersion);
    }

    /** Records confirmed VK acceptance and consumes budget exactly once. Idempotent. */
    @Transactional
    public void recordSendSuccess(UUID reservationId, String remotePostId, Instant sentAt) {
        if (reservationId == null) {
            return;
        }
        Instant ts = sentAt == null ? Instant.now() : sentAt;
        jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'consumed',
                            actual_sent_at = COALESCE(actual_sent_at, :sentAt),
                            remote_post_id = COALESCE(remote_post_id, :remotePostId),
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :sentAt
                        WHERE id = :id
                          AND state IN ('in_flight', 'unknown_outcome', 'reserved')
                        """)
                .param("id", reservationId)
                .param("sentAt", Timestamp.from(ts))
                .param("remotePostId", remotePostId)
                .update();
    }

    /** Reconciles an unknown-outcome or reserved slot when VK already accepted the post. */
    @Transactional
    public void recordSendSuccessByPublication(UUID publicationId, String remotePostId, Instant sentAt) {
        if (publicationId == null) {
            return;
        }
        Instant ts = sentAt == null ? Instant.now() : sentAt;
        jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'consumed',
                            actual_sent_at = COALESCE(actual_sent_at, :sentAt),
                            remote_post_id = COALESCE(remote_post_id, :remotePostId),
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :sentAt
                        WHERE publication_id = :pubId
                          AND state IN ('in_flight', 'unknown_outcome', 'reserved')
                        """)
                .param("pubId", publicationId)
                .param("sentAt", Timestamp.from(ts))
                .param("remotePostId", remotePostId)
                .update();
    }

    /**
     * Holds the slot after a timeout / ambiguous failure so neither the 180s gap nor the 24h cap
     * can be bypassed before reconciliation confirms whether VK created the post.
     */
    @Transactional
    public void recordSendUnknownOutcome(UUID reservationId, Instant attemptedAt) {
        if (reservationId == null) {
            return;
        }
        Instant ts = attemptedAt == null ? Instant.now() : attemptedAt;
        jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'unknown_outcome',
                            actual_sent_at = :ts,
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :ts
                        WHERE id = :id AND state = 'in_flight'
                        """)
                .param("id", reservationId)
                .param("ts", Timestamp.from(ts))
                .update();
    }

    /**
     * Releases the slot when VK explicitly refused the call before creating a post (e.g. error 9/14/29,
     * validation error, auth error). Budget is not consumed.
     */
    @Transactional
    public void recordSendRefused(UUID reservationId, Instant now) {
        if (reservationId == null) {
            return;
        }
        Instant ts = now == null ? Instant.now() : now;
        jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'released',
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :now
                        WHERE id = :id AND state = 'in_flight'
                        """)
                .param("id", reservationId)
                .param("now", Timestamp.from(ts))
                .update();
    }

    /**
     * Cancels a delivery's active reservation under the per-account lock and bumps {@code
     * publications.safe_queue_version} so any stale worker exits without calling VK. Optionally
     * marks cancelled grabber posts for soft hiding after 24 hours.
     */
    @Transactional
    public int cancelReservation(UUID publicationId, Instant publicationRunAt, Instant now, boolean hideAfter24h) {
        Instant ts = now == null ? Instant.now() : now;
        Optional<UUID> accountId = findAccountIdForPublication(publicationId, publicationRunAt);
        accountId.ifPresent(this::lockAccount);
        int released = jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'cancelled',
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :now
                        WHERE publication_id = :pubId
                          AND state IN ('reserved', 'in_flight', 'unknown_outcome')
                        """)
                .param("pubId", publicationId)
                .param("now", Timestamp.from(ts))
                .update();
        Timestamp hideAt = hideAfter24h ? Timestamp.from(ts.plus(VkGrabberQueueConfig.CANCELLED_HIDE_AFTER)) : null;
        jdbc.sql(
                        """
                        UPDATE publications
                        SET state = 'cancelled',
                            safe_queue_version = safe_queue_version + 1,
                            safe_queue_expired_hidden_at = COALESCE(safe_queue_expired_hidden_at, :hideAt),
                            locked_by = NULL,
                            locked_until = NULL
                        WHERE id = :pubId AND run_at = :runAt
                          AND state NOT IN ('succeeded', 'cancelled')
                        """)
                .param("pubId", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .param("hideAt", hideAt)
                .update();
        PostStatusRefresher.refreshByPublication(jdbc, publicationId, publicationRunAt);
        return released;
    }

    /**
     * Cancels any active reservation for a publication under the per-account lock without mutating
     * JPA-managed {@code publications}/{@code posts} rows (used by JPA services that update
     * {@code PublicationEntity} in the same transaction).
     */
    @Transactional
    public int releaseReservationOnCancel(UUID publicationId, Instant publicationRunAt, Instant now) {
        if (publicationId == null) {
            return 0;
        }
        Instant ts = now == null ? Instant.now() : now;
        if (publicationRunAt != null) {
            findAccountIdForPublication(publicationId, publicationRunAt).ifPresent(this::lockAccount);
        }
        return jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'cancelled',
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :now
                        WHERE publication_id = :pubId
                          AND state IN ('reserved', 'in_flight', 'unknown_outcome')
                        """)
                .param("pubId", publicationId)
                .param("now", Timestamp.from(ts))
                .update();
    }

    /**
     * Releases any active reservation for a publication that has transitioned to a permanent
     * failure state. Does not modify publication state (caller owns that transition).
     */
    @Transactional
    public int releaseReservationOnFailure(UUID publicationId, Instant publicationRunAt, Instant now) {
        if (publicationId == null) {
            return 0;
        }
        Instant ts = now == null ? Instant.now() : now;
        if (publicationRunAt != null) {
            findAccountIdForPublication(publicationId, publicationRunAt).ifPresent(this::lockAccount);
        }
        return jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'released',
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :now
                        WHERE publication_id = :pubId
                          AND state IN ('reserved', 'in_flight')
                        """)
                .param("pubId", publicationId)
                .param("now", Timestamp.from(ts))
                .update();
    }

    /**
     * Reschedules an active reservation to a new slot and bumps {@code safe_queue_version} so any
     * stale worker holding an older version exits without sending.
     */
    @Transactional
    public boolean rescheduleReservation(
            UUID publicationId, Instant publicationRunAt, Instant newSlotAt, String reason, Instant now) {
        Instant ts = now == null ? Instant.now() : now;
        findAccountIdForPublication(publicationId, publicationRunAt).ifPresent(this::lockAccount);
        int updated = jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET slot_at = :slotAt,
                            shift_reason = :reason,
                            plan_version = plan_version + 1,
                            updated_at = :now
                        WHERE publication_id = :pubId AND state = 'reserved'
                        """)
                .param("slotAt", Timestamp.from(newSlotAt))
                .param("reason", reason)
                .param("now", Timestamp.from(ts))
                .param("pubId", publicationId)
                .update();
        jdbc.sql(
                        """
                        UPDATE publications
                        SET safe_queue_slot_at = :slotAt,
                            next_attempt_at = :slotAt,
                            safe_queue_version = safe_queue_version + 1,
                            safe_queue_shift_reason = :reason
                        WHERE id = :pubId AND run_at = :runAt
                          AND state NOT IN ('succeeded', 'cancelled')
                        """)
                .param("slotAt", Timestamp.from(newSlotAt))
                .param("reason", reason)
                .param("pubId", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .update();
        return updated > 0;
    }

    /**
     * Sweeps grabber reservations whose freshness TTL ({@code expires_at}) has elapsed for accounts
     * with safe-queue mode enabled, acquiring the per-account lock before cancelling.
     */
    @Transactional
    public int expireStaleGrabberReservations(Instant now) {
        Instant ts = now == null ? Instant.now() : now;
        List<ExpiredRow> expired = jdbc.sql(
                        """
                        SELECT r.social_account_id, r.id, r.publication_id, r.publication_run_at, p.post_id
                        FROM vk_grabber_slot_reservations r
                        JOIN social_accounts sa ON sa.id = r.social_account_id
                        JOIN publications p ON p.id = r.publication_id AND p.run_at = r.publication_run_at
                        JOIN posts po ON po.id = p.post_id
                        WHERE sa.grabber_safe_queue_enabled = true
                          AND sa.grabber_safe_queue_enabled_at IS NOT NULL
                          AND p.created_at >= sa.grabber_safe_queue_enabled_at
                          AND r.state = 'reserved'
                          AND r.expires_at IS NOT NULL
                          AND r.expires_at <= :now
                          AND po.source_type IN ('grabber', 'rss')
                          AND p.state IN ('pending', 'queued', 'failed_retryable')
                        ORDER BY r.social_account_id ASC, r.id ASC
                        """)
                .param("now", Timestamp.from(ts))
                .query((rs, rowNum) -> new ExpiredRow(
                        rs.getObject("social_account_id", UUID.class),
                        rs.getObject("id", UUID.class),
                        rs.getObject("publication_id", UUID.class),
                        rs.getTimestamp("publication_run_at").toInstant(),
                        rs.getObject("post_id", UUID.class)))
                .list();
        return expireGroupedByAccount(expired, ts);
    }

    /**
     * Read-only count of all grabber/rss VK wall deliveries (regardless of per-account safe-queue
     * mode) whose per-rule freshness TTL has elapsed from queue entry and would be cancelled if
     * {@code posts.vk.grabber-freshness.enabled=true}. Excludes {@code waiting_permissions} (#188
     * 4h rule) and active {@code in_flight} / {@code unknown_outcome} rows.
     */
    public int countStaleGrabberDeliveries(Instant now) {
        Instant ts = now == null ? Instant.now() : now;
        String sql =
                """
                SELECT count(*)
                FROM publications p
                JOIN posts po ON po.id = p.post_id
                JOIN channels c ON c.id = p.channel_id
                JOIN social_accounts sa ON sa.id = c.social_account_id
                LEFT JOIN automation_rules ar ON ar.id::text = po.source_ref->>'ruleId'
                LEFT JOIN vk_grabber_slot_reservations r
                       ON r.publication_id = p.id
                      AND r.state IN ('reserved', 'in_flight', 'unknown_outcome')
                CROSS JOIN LATERAL (
                    SELECT CASE
                        WHEN r.expires_at IS NOT NULL THEN r.expires_at
                        WHEN p.created_at IS NOT NULL THEN p.created_at + (__RULE_TTL__)
                        ELSE NULL
                    END AS effective_expires_at
                ) e
                WHERE sa.grabber_safe_queue_enabled = true
                  AND sa.grabber_safe_queue_enabled_at IS NOT NULL
                  AND p.created_at >= sa.grabber_safe_queue_enabled_at
                  AND p.network = 'vk'
                  AND coalesce(po.content_kind, 'post') <> 'story'
                  AND po.source_type IN ('grabber', 'rss')
                  AND p.state IN ('pending', 'queued', 'failed_retryable')
                  AND p.remote_post_id IS NULL
                  AND (r.id IS NULL OR r.state = 'reserved')
                  AND e.effective_expires_at IS NOT NULL
                  AND e.effective_expires_at <= :now
                """;
        Integer count = jdbc.sql(sql.replace("__RULE_TTL__", RULE_FRESHNESS_TTL_SQL))
                .param("now", Timestamp.from(ts))
                .query(Integer.class)
                .single();
        return count == null ? 0 : count;
    }

    /**
     * SQL equivalent of {@link VkGrabberQueueConfig#parseRuleFreshnessTtl(String, Long)} for the
     * joined rule {@code ar}: ISO-8601 {@code schedule.freshness_ttl} (days / hours / minutes /
     * seconds, optional leading {@code +}), else positive {@code schedule.freshness_hours}, else the
     * 24h default. Anything Java's {@code Duration.parse} rejects falls through the same way.
     */
    private static final String RULE_FRESHNESS_TTL_SQL =
            """
            CASE
              WHEN btrim(ar.config->'schedule'->>'freshness_ttl') ~ '^[+]?P([0-9]+D)?(T(?=[0-9])([0-9]+H)?([0-9]+M)?([0-9]+([.][0-9]+)?S)?)?$'
                   AND btrim(ar.config->'schedule'->>'freshness_ttl') ~ '[0-9]'
                   AND (coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+)D'), '0')::numeric * 86400
                      + coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+)H'), '0')::numeric * 3600
                      + coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+)M'), '0')::numeric * 60
                      + coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+(?:[.][0-9]+)?)S'), '0')::numeric) > 0
                THEN (coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+)D'), '0')::numeric * 86400
                      + coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+)H'), '0')::numeric * 3600
                      + coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+)M'), '0')::numeric * 60
                      + coalesce(substring(btrim(ar.config->'schedule'->>'freshness_ttl') from '([0-9]+(?:[.][0-9]+)?)S'), '0')::numeric)
                     * interval '1 second'
              WHEN (ar.config->'schedule'->>'freshness_hours') ~ '^[0-9]+$'
                   AND (ar.config->'schedule'->>'freshness_hours')::numeric > 0
                THEN (ar.config->'schedule'->>'freshness_hours')::numeric * interval '1 hour'
              ELSE interval '24 hours'
            END
            """;

    /**
     * Mode-independent freshness sweep: cancels all grabber/rss VK wall deliveries whose per-rule
     * freshness TTL has elapsed (both mode-ON and mode-OFF accounts), acquiring the per-account
     * lock before mutating each account's rows. Never touches manual posts, {@code
     * waiting_permissions}, {@code in_flight}, or {@code unknown_outcome}.
     */
    @Transactional
    public int expireStaleGrabberDeliveries(Instant now) {
        Instant ts = now == null ? Instant.now() : now;
        List<ExpiredRow> stale = findStaleGrabberDeliveries(ts);
        return expireGroupedByAccount(stale, ts);
    }

    private List<ExpiredRow> findStaleGrabberDeliveries(Instant now) {
        List<FreshnessCandidateRow> candidates = jdbc.sql(
                        """
                        SELECT c.social_account_id,
                               r.id AS reservation_id,
                               r.expires_at AS res_expires_at,
                               p.id AS publication_id,
                               p.run_at AS publication_run_at,
                               p.post_id,
                               p.created_at AS pub_created_at,
                               ar.config->'schedule'->>'freshness_ttl' AS rule_freshness_ttl,
                               CASE WHEN (ar.config->'schedule'->>'freshness_hours') ~ '^[0-9]+$'
                                    THEN (ar.config->'schedule'->>'freshness_hours')::bigint END AS rule_freshness_hours
                        FROM publications p
                        JOIN posts po ON po.id = p.post_id
                        JOIN channels c ON c.id = p.channel_id
                        JOIN social_accounts sa ON sa.id = c.social_account_id
                        LEFT JOIN automation_rules ar ON ar.id::text = po.source_ref->>'ruleId'
                        LEFT JOIN vk_grabber_slot_reservations r
                               ON r.publication_id = p.id
                              AND r.state IN ('reserved', 'in_flight', 'unknown_outcome')
                        WHERE sa.grabber_safe_queue_enabled = true
                          AND sa.grabber_safe_queue_enabled_at IS NOT NULL
                          AND p.created_at >= sa.grabber_safe_queue_enabled_at
                          AND p.network = 'vk'
                          AND coalesce(po.content_kind, 'post') <> 'story'
                          AND po.source_type IN ('grabber', 'rss')
                          AND p.state IN ('pending', 'queued', 'failed_retryable')
                          AND p.remote_post_id IS NULL
                          AND (r.id IS NULL OR r.state = 'reserved')
                        ORDER BY c.social_account_id ASC NULLS LAST, p.id ASC
                        """)
                .query((rs, rowNum) -> new FreshnessCandidateRow(
                        rs.getObject("social_account_id", UUID.class),
                        rs.getObject("reservation_id", UUID.class),
                        rs.getTimestamp("res_expires_at") == null
                                ? null
                                : rs.getTimestamp("res_expires_at").toInstant(),
                        rs.getObject("publication_id", UUID.class),
                        rs.getTimestamp("publication_run_at").toInstant(),
                        rs.getObject("post_id", UUID.class),
                        rs.getTimestamp("pub_created_at") == null
                                ? null
                                : rs.getTimestamp("pub_created_at").toInstant(),
                        rs.getString("rule_freshness_ttl"),
                        rs.getObject("rule_freshness_hours") == null
                                ? null
                                : ((Number) rs.getObject("rule_freshness_hours")).longValue()))
                .list();
        List<ExpiredRow> stale = new ArrayList<>();
        for (FreshnessCandidateRow row : candidates) {
            Instant effectiveExpiresAt = row.resExpiresAt();
            if (effectiveExpiresAt == null && row.pubCreatedAt() != null) {
                Duration ttl =
                        VkGrabberQueueConfig.parseRuleFreshnessTtl(row.ruleFreshnessTtl(), row.ruleFreshnessHours());
                effectiveExpiresAt = row.pubCreatedAt().plus(ttl);
            }
            if (effectiveExpiresAt != null && !now.isBefore(effectiveExpiresAt)) {
                stale.add(new ExpiredRow(
                        row.socialAccountId(),
                        row.reservationId(),
                        row.publicationId(),
                        row.publicationRunAt(),
                        row.postId()));
            }
        }
        return stale;
    }

    private int expireGroupedByAccount(List<ExpiredRow> rows, Instant ts) {
        if (rows.isEmpty()) {
            return 0;
        }
        Map<UUID, List<ExpiredRow>> byAccount = new TreeMap<>();
        List<ExpiredRow> unattached = new ArrayList<>();
        for (ExpiredRow row : rows) {
            if (row.socialAccountId() != null) {
                byAccount
                        .computeIfAbsent(row.socialAccountId(), k -> new ArrayList<>())
                        .add(row);
            } else {
                unattached.add(row);
            }
        }
        int expiredCount = 0;
        for (var entry : byAccount.entrySet()) {
            lockAccount(entry.getKey());
            for (ExpiredRow row : entry.getValue()) {
                if (expireSingleReservation(
                        row.reservationId(), row.publicationId(), row.publicationRunAt(), row.postId(), ts, false)) {
                    expiredCount++;
                }
            }
        }
        for (ExpiredRow row : unattached) {
            if (expireSingleReservation(
                    row.reservationId(), row.publicationId(), row.publicationRunAt(), row.postId(), ts, false)) {
                expiredCount++;
            }
        }
        return expiredCount;
    }

    public Optional<Instant> activeReservationExpiresAt(UUID publicationId) {
        if (publicationId == null) {
            return Optional.empty();
        }
        return jdbc.sql(
                        """
                        SELECT expires_at
                        FROM vk_grabber_slot_reservations
                        WHERE publication_id = :pubId
                          AND state IN ('reserved', 'in_flight', 'unknown_outcome')
                          AND expires_at IS NOT NULL
                        """)
                .param("pubId", publicationId)
                .query((rs, rowNum) -> rs.getTimestamp("expires_at").toInstant())
                .optional();
    }

    /** Returns the timestamp since which a publication has been in {@code unknown_outcome}, if any. */
    public Optional<Instant> unknownOutcomeSince(UUID publicationId) {
        if (publicationId == null) {
            return Optional.empty();
        }
        return jdbc.sql(
                        """
                        SELECT COALESCE(updated_at, actual_sent_at) AS ts
                        FROM vk_grabber_slot_reservations
                        WHERE publication_id = :pubId
                          AND state = 'unknown_outcome'
                        """)
                .param("pubId", publicationId)
                .query((rs, rowNum) -> rs.getTimestamp("ts").toInstant())
                .optional();
    }

    /**
     * Finds {@code unknown_outcome} reservations older than {@code minAge} whose publications are
     * still unresolved, so the queue-side reconciler can verify them against VK.
     */
    public List<UnknownOutcomeCandidate> findUnknownOutcomeCandidates(Instant now, Duration minAge, int limit) {
        Instant ts = now == null ? Instant.now() : now;
        Duration delay = minAge == null ? VkGrabberQueueConfig.DEFAULT_UNKNOWN_OUTCOME_RECONCILE_DELAY : minAge;
        Instant cutoff = ts.minus(delay);
        int maxRows = Math.max(1, Math.min(limit, 500));
        return jdbc.sql(
                        """
                        SELECT r.id AS reservation_id,
                               r.social_account_id,
                               p.id AS publication_id,
                               p.run_at AS publication_run_at,
                               p.workspace_id,
                               p.post_id,
                               p.channel_id,
                               c.external_id AS external_channel_id,
                               p.idempotency_key,
                               coalesce(v.content->>'text', po.base_content->>'text', '') AS content_text,
                               v.options::text AS options_json,
                               COALESCE(r.updated_at, r.actual_sent_at) AS unknown_since
                        FROM vk_grabber_slot_reservations r
                        JOIN publications p ON p.id = r.publication_id AND p.run_at = r.publication_run_at
                        JOIN posts po ON po.id = p.post_id
                        JOIN channels c ON c.id = p.channel_id
                        LEFT JOIN post_variants v ON v.id = p.variant_id
                        WHERE r.state = 'unknown_outcome'
                          AND COALESCE(r.updated_at, r.actual_sent_at) <= :cutoff
                          AND p.state NOT IN ('succeeded', 'cancelled')
                          AND p.remote_post_id IS NULL
                        ORDER BY COALESCE(r.updated_at, r.actual_sent_at) ASC, r.id ASC
                        LIMIT :lim
                        """)
                .param("cutoff", Timestamp.from(cutoff))
                .param("lim", maxRows)
                .query((rs, rowNum) -> new UnknownOutcomeCandidate(
                        rs.getObject("reservation_id", UUID.class),
                        rs.getObject("social_account_id", UUID.class),
                        rs.getObject("publication_id", UUID.class),
                        rs.getTimestamp("publication_run_at").toInstant(),
                        rs.getObject("workspace_id", UUID.class),
                        rs.getObject("post_id", UUID.class),
                        rs.getObject("channel_id", UUID.class),
                        rs.getString("external_channel_id"),
                        rs.getString("idempotency_key"),
                        rs.getString("content_text"),
                        rs.getString("options_json"),
                        rs.getTimestamp("unknown_since").toInstant()))
                .list();
    }

    /**
     * Releases an {@code unknown_outcome} reservation after VK reconciliation definitively confirmed
     * the post was NOT created, and replans the delivery to a new future slot (never immediate
     * resend, never burns publication attempts).
     */
    @Transactional
    public Optional<Instant> releaseUnknownOutcomeAndReplan(
            UUID accountId, UUID publicationId, Instant publicationRunAt, Instant now, Random random) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(publicationId, "publicationId");
        Objects.requireNonNull(publicationRunAt, "publicationRunAt");
        Instant clockNow = now == null ? Instant.now() : now;
        Random rng = random == null ? ThreadLocalRandom.current() : random;

        Optional<AccountSettings> locked = lockAccount(accountId);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        AccountSettings settings = locked.get();

        Optional<QueuedExpiry> existing = jdbc.sql(
                        """
                        SELECT id, queued_at, expires_at
                        FROM vk_grabber_slot_reservations
                        WHERE publication_id = :pubId
                          AND state = 'unknown_outcome'
                        """)
                .param("pubId", publicationId)
                .query((rs, rowNum) -> new QueuedExpiry(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("queued_at") == null
                                ? clockNow
                                : rs.getTimestamp("queued_at").toInstant(),
                        rs.getTimestamp("expires_at") == null
                                ? null
                                : rs.getTimestamp("expires_at").toInstant()))
                .optional();
        if (existing.isEmpty()) {
            return Optional.empty();
        }

        // Release unknown_outcome row first so it stops consuming cap/gap.
        int released = jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'released',
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :now
                        WHERE id = :id AND state = 'unknown_outcome'
                        """)
                .param("id", existing.get().reservationId())
                .param("now", Timestamp.from(clockNow))
                .update();
        if (released == 0) {
            return Optional.empty();
        }

        // Plan a new future slot (at least 180-300s ahead: never immediate resend).
        int extraGap = VkGrabberQueueConfig.MIN_GAP_SECONDS
                + rng.nextInt(VkGrabberQueueConfig.MAX_GAP_SECONDS - VkGrabberQueueConfig.MIN_GAP_SECONDS + 1);
        Instant earliest = clockNow.plusSeconds(extraGap);
        ZoneId zone = settings.zoneId();
        VkGrabberSlotPlanner.AccountHistory history =
                loadAccountHistory(accountId, settings.publishPausedUntil(), zone, clockNow);
        VkGrabberSlotPlanner.PlannedSlot slot = VkGrabberSlotPlanner.planBatch(
                        history,
                        List.of(new VkGrabberSlotPlanner.SlotRequest(publicationId, publicationRunAt, earliest)),
                        clockNow,
                        settings.dailyLimit(),
                        zone,
                        rng)
                .getFirst();

        Instant queuedAt = existing.get().queuedAt();
        Instant expiresAt = existing.get().expiresAt();
        if (expiresAt == null) {
            UUID postId = jdbc.sql("SELECT post_id FROM publications WHERE id = :id AND run_at = :runAt")
                    .param("id", publicationId)
                    .param("runAt", Timestamp.from(publicationRunAt))
                    .query(UUID.class)
                    .optional()
                    .orElse(null);
            expiresAt = queuedAt.plus(resolveRuleFreshnessTtl(postId));
        }

        String reason = VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME_REPLANNED;
        jdbc.sql(
                        """
                        INSERT INTO vk_grabber_slot_reservations (
                            id, social_account_id, publication_id, publication_run_at,
                            slot_at, plan_version, shift_reason, state, queued_at, expires_at,
                            created_at, updated_at
                        ) VALUES (
                            :id, :accountId, :pubId, :pubRunAt,
                            :slotAt, 1, :reason, 'reserved', :queuedAt, :expiresAt,
                            :now, :now
                        )
                        ON CONFLICT (publication_id)
                            WHERE state IN ('reserved', 'in_flight', 'unknown_outcome')
                        DO NOTHING
                        """)
                .param("id", UuidV7.generate())
                .param("accountId", accountId)
                .param("pubId", publicationId)
                .param("pubRunAt", Timestamp.from(publicationRunAt))
                .param("slotAt", Timestamp.from(slot.slotAt()))
                .param("reason", reason)
                .param("queuedAt", Timestamp.from(queuedAt))
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("now", Timestamp.from(clockNow))
                .update();

        jdbc.sql(
                        """
                        UPDATE publications
                        SET state = 'pending',
                            safe_queue_slot_at = :slotAt,
                            next_attempt_at = :slotAt,
                            safe_queue_version = safe_queue_version + 1,
                            safe_queue_shift_reason = :reason,
                            error_code = NULL,
                            error_message = NULL,
                            locked_by = NULL,
                            locked_until = NULL
                        WHERE id = :pubId AND run_at = :pubRunAt
                          AND state NOT IN ('succeeded', 'cancelled')
                        """)
                .param("slotAt", Timestamp.from(slot.slotAt()))
                .param("reason", reason)
                .param("pubId", publicationId)
                .param("pubRunAt", Timestamp.from(publicationRunAt))
                .update();
        PostStatusRefresher.refreshByPublication(jdbc, publicationId, publicationRunAt);
        return Optional.of(slot.slotAt());
    }

    /**
     * Replans pending/retryable grabber deliveries for an account after a pause or reconnect,
     * spacing them one slot at a time (180-300 s, sliding 24h cap) starting no earlier than
     * {@code earliestAt}. Preserves stored per-delivery {@code queued_at} / {@code expires_at} and
     * per-rule freshness TTL. Never touches other accounts and never rewrites {@code
     * publications.run_at}.
     */
    @Transactional
    public int replanAccountDeliveries(
            UUID accountId,
            List<DeliveryRef> deliveries,
            Instant earliestAt,
            String reason,
            Instant now,
            Random random) {
        Objects.requireNonNull(accountId, "accountId");
        if (deliveries == null || deliveries.isEmpty() || !isModeEnabled(accountId)) {
            return 0;
        }
        Instant clockNow = now == null ? Instant.now() : now;
        Instant baseEarliest = earliestAt == null || earliestAt.isBefore(clockNow) ? clockNow : earliestAt;
        Random rng = random == null ? ThreadLocalRandom.current() : random;

        Optional<AccountSettings> locked = lockAccount(accountId);
        if (locked.isEmpty() || !locked.get().enabled()) {
            return 0;
        }
        AccountSettings settings = locked.get();
        Instant enabledAt = ensureEnabledAtLocked(settings, clockNow);

        // Exclude pre-existing deliveries created before safe-queue mode was enabled for this account.
        List<UUID> candidateIds =
                deliveries.stream().map(DeliveryRef::publicationId).distinct().toList();
        Set<UUID> eligibleIds = new HashSet<>(jdbc.sql(
                        """
                        SELECT id
                        FROM publications
                        WHERE id IN (:ids)
                          AND created_at >= :enabledAt
                        """)
                .param("ids", candidateIds)
                .param("enabledAt", Timestamp.from(enabledAt))
                .query(UUID.class)
                .list());
        List<DeliveryRef> eligibleDeliveries = deliveries.stream()
                .filter(d -> eligibleIds.contains(d.publicationId()))
                .toList();
        if (eligibleDeliveries.isEmpty()) {
            return 0;
        }

        // Capture stored queued_at / expires_at from existing reservations before releasing them.
        List<UUID> pubIds = eligibleDeliveries.stream()
                .map(DeliveryRef::publicationId)
                .distinct()
                .toList();
        Map<UUID, QueuedExpiry> priorExpiries = new HashMap<>();
        jdbc.sql(
                        """
                        SELECT id, publication_id, queued_at, expires_at
                        FROM vk_grabber_slot_reservations
                        WHERE social_account_id = :accountId
                          AND publication_id IN (:ids)
                          AND state = 'reserved'
                        """)
                .param("accountId", accountId)
                .param("ids", pubIds)
                .query((rs, rowNum) -> {
                    UUID pubId = rs.getObject("publication_id", UUID.class);
                    priorExpiries.put(
                            pubId,
                            new QueuedExpiry(
                                    rs.getObject("id", UUID.class),
                                    rs.getTimestamp("queued_at") == null
                                            ? null
                                            : rs.getTimestamp("queued_at").toInstant(),
                                    rs.getTimestamp("expires_at") == null
                                            ? null
                                            : rs.getTimestamp("expires_at").toInstant()));
                    return null;
                })
                .list();

        jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'released',
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :now
                        WHERE social_account_id = :accountId
                          AND publication_id IN (:ids)
                          AND state = 'reserved'
                        """)
                .param("accountId", accountId)
                .param("ids", pubIds)
                .param("now", Timestamp.from(clockNow))
                .update();

        ZoneId zone = settings.zoneId();
        VkGrabberSlotPlanner.AccountHistory history =
                loadAccountHistory(accountId, settings.publishPausedUntil(), zone, clockNow);
        List<VkGrabberSlotPlanner.SlotRequest> reqs = eligibleDeliveries.stream()
                .map(d -> new VkGrabberSlotPlanner.SlotRequest(
                        d.publicationId(),
                        d.publicationRunAt(),
                        d.earliestAt() != null && d.earliestAt().isAfter(baseEarliest) ? d.earliestAt() : baseEarliest))
                .toList();
        List<VkGrabberSlotPlanner.PlannedSlot> planned =
                VkGrabberSlotPlanner.planBatch(history, reqs, baseEarliest, settings.dailyLimit(), zone, rng);

        int count = 0;
        for (VkGrabberSlotPlanner.PlannedSlot slot : planned) {
            QueuedExpiry prior = priorExpiries.get(slot.publicationId());
            Instant queuedAt;
            Instant expiresAt;
            if (prior != null && prior.expiresAt() != null) {
                queuedAt = prior.queuedAt() != null ? prior.queuedAt() : clockNow;
                expiresAt = prior.expiresAt();
            } else {
                PubCreatedPost pubMeta = jdbc.sql(
                                "SELECT post_id, created_at FROM publications WHERE id = :id AND run_at = :runAt")
                        .param("id", slot.publicationId())
                        .param("runAt", Timestamp.from(slot.publicationRunAt()))
                        .query((rs, rowNum) -> new PubCreatedPost(
                                rs.getObject("post_id", UUID.class),
                                rs.getTimestamp("created_at") == null
                                        ? clockNow
                                        : rs.getTimestamp("created_at").toInstant()))
                        .optional()
                        .orElse(new PubCreatedPost(null, clockNow));
                queuedAt = prior != null && prior.queuedAt() != null ? prior.queuedAt() : pubMeta.createdAt();
                expiresAt = queuedAt.plus(resolveRuleFreshnessTtl(pubMeta.postId()));
            }

            String shiftReason = reason != null ? reason : slot.shiftReason();
            int inserted = jdbc.sql(
                            """
                            INSERT INTO vk_grabber_slot_reservations (
                                id, social_account_id, publication_id, publication_run_at,
                                slot_at, plan_version, shift_reason, state, queued_at, expires_at,
                                created_at, updated_at
                            ) VALUES (
                                :id, :accountId, :pubId, :pubRunAt,
                                :slotAt, 1, :reason, 'reserved', :queuedAt, :expiresAt,
                                :now, :now
                            )
                            ON CONFLICT (publication_id)
                                WHERE state IN ('reserved', 'in_flight', 'unknown_outcome')
                            DO NOTHING
                            """)
                    .param("id", UuidV7.generate())
                    .param("accountId", accountId)
                    .param("pubId", slot.publicationId())
                    .param("pubRunAt", Timestamp.from(slot.publicationRunAt()))
                    .param("slotAt", Timestamp.from(slot.slotAt()))
                    .param("reason", shiftReason)
                    .param("queuedAt", Timestamp.from(queuedAt))
                    .param("expiresAt", Timestamp.from(expiresAt))
                    .param("now", Timestamp.from(clockNow))
                    .update();
            if (inserted > 0) {
                jdbc.sql(
                                """
                                UPDATE publications
                                SET safe_queue_slot_at = :slotAt,
                                    next_attempt_at = :slotAt,
                                    safe_queue_version = safe_queue_version + 1,
                                    safe_queue_shift_reason = :reason
                                WHERE id = :pubId AND run_at = :pubRunAt
                                  AND state NOT IN ('succeeded', 'cancelled')
                                """)
                        .param("slotAt", Timestamp.from(slot.slotAt()))
                        .param("reason", shiftReason)
                        .param("pubId", slot.publicationId())
                        .param("pubRunAt", Timestamp.from(slot.publicationRunAt()))
                        .update();
                count++;
            }
        }
        return count;
    }

    /**
     * Marks unknown_outcome reservations stuck longer than {@code threshold} with a visible
     * publication error code ({@code vk_grabber_unknown_outcome_stuck}) without resending.
     */
    @Transactional
    public int flagStuckUnknownOutcome(Instant now, Duration threshold) {
        Instant clockNow = now == null ? Instant.now() : now;
        Duration limit = threshold == null ? VkGrabberQueueConfig.DEFAULT_UNKNOWN_OUTCOME_STUCK_THRESHOLD : threshold;
        Instant cutoff = clockNow.minus(limit);
        return jdbc.sql(
                        """
                        UPDATE publications p
                        SET error_code = :code,
                            error_message = :msg,
                            safe_queue_shift_reason = :code
                        FROM vk_grabber_slot_reservations r
                        WHERE r.publication_id = p.id
                          AND r.publication_run_at = p.run_at
                          AND r.state = 'unknown_outcome'
                          AND r.updated_at <= :cutoff
                          AND p.state NOT IN ('succeeded', 'cancelled')
                          AND coalesce(p.error_code, '') <> :code
                        """)
                .param("code", VkGrabberQueueConfig.ERROR_UNKNOWN_OUTCOME_STUCK)
                .param("msg", VkGrabberQueueConfig.russianReason(VkGrabberQueueConfig.ERROR_UNKNOWN_OUTCOME_STUCK))
                .param("cutoff", Timestamp.from(cutoff))
                .update();
    }

    public boolean isHiddenFromList(UUID publicationId, Instant publicationRunAt, Instant now) {
        Instant ts = now == null ? Instant.now() : now;
        Integer count = jdbc.sql(
                        """
                        SELECT count(*)
                        FROM publications p
                        JOIN posts po ON po.id = p.post_id
                        WHERE p.id = :id AND p.run_at = :runAt
                          AND NOT ("""
                                + VkGrabberQueueConfig.VISIBLE_IN_LIST_SQL + ")")
                .param("id", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .param("now", Timestamp.from(ts))
                .query(Integer.class)
                .single();
        return count != null && count > 0;
    }

    private Optional<UUID> findAccountIdForPublication(UUID publicationId, Instant publicationRunAt) {
        return jdbc.sql(
                        """
                        SELECT c.social_account_id
                        FROM publications p
                        JOIN channels c ON c.id = p.channel_id
                        WHERE p.id = :pubId AND p.run_at = :runAt
                          AND c.social_account_id IS NOT NULL
                        """)
                .param("pubId", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .query(UUID.class)
                .optional();
    }

    private Duration resolveRuleFreshnessTtl(UUID postId) {
        if (postId == null) {
            return VkGrabberQueueConfig.DEFAULT_FRESHNESS;
        }
        return resolveRuleFreshnessTtls(List.of(postId)).getOrDefault(postId, VkGrabberQueueConfig.DEFAULT_FRESHNESS);
    }

    private Map<UUID, Duration> resolveRuleFreshnessTtls(List<UUID> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Duration> out = new LinkedHashMap<>();
        jdbc.sql(
                        """
                        SELECT po.id AS post_id,
                               ar.config->'schedule'->>'freshness_ttl' AS freshness_ttl,
                               CASE WHEN (ar.config->'schedule'->>'freshness_hours') ~ '^[0-9]+$'
                                    THEN (ar.config->'schedule'->>'freshness_hours')::bigint END AS freshness_hours
                        FROM posts po
                        LEFT JOIN automation_rules ar ON ar.id::text = po.source_ref->>'ruleId'
                        WHERE po.id IN (:ids)
                        """)
                .param("ids", postIds)
                .query((rs, rowNum) -> {
                    UUID pid = rs.getObject("post_id", UUID.class);
                    String rawIso = rs.getString("freshness_ttl");
                    Object rawHoursObj = rs.getObject("freshness_hours");
                    Long rawHours = rawHoursObj == null ? null : ((Number) rawHoursObj).longValue();
                    out.put(pid, VkGrabberQueueConfig.parseRuleFreshnessTtl(rawIso, rawHours));
                    return null;
                })
                .list();
        return out;
    }

    private Optional<AccountSettings> lockAccount(UUID accountId) {
        return jdbc.sql(
                        """
                        SELECT id, grabber_safe_queue_enabled, grabber_safe_queue_enabled_at,
                               grabber_daily_limit, timezone,
                               publish_paused_until, publish_pause_reason
                        FROM social_accounts
                        WHERE id = :id
                        FOR UPDATE
                        """)
                .param("id", accountId)
                .query((rs, rowNum) -> mapSettings(rs))
                .optional();
    }

    private Instant ensureEnabledAtLocked(AccountSettings settings, Instant clockNow) {
        if (settings.enabledAt() != null) {
            return settings.enabledAt();
        }
        jdbc.sql(
                        """
                        UPDATE social_accounts
                        SET grabber_safe_queue_enabled_at = :now,
                            updated_at = now()
                        WHERE id = :id AND grabber_safe_queue_enabled = true AND grabber_safe_queue_enabled_at IS NULL
                        """)
                .param("now", Timestamp.from(clockNow))
                .param("id", settings.accountId())
                .update();
        return clockNow;
    }

    private static Instant dualWindowCutoff(Instant now, ZoneId zone) {
        Instant slidingCutoff = now.minus(VkGrabberQueueConfig.SLIDING_WINDOW);
        Instant dayStart = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant();
        return dayStart.isBefore(slidingCutoff) ? dayStart : slidingCutoff;
    }

    private VkGrabberSlotPlanner.AccountHistory loadAccountHistory(
            UUID accountId, Instant pausedUntil, ZoneId zone, Instant now) {
        Instant cutoff = dualWindowCutoff(now, zone);
        List<Instant> windowTimestamps = jdbc.sql(
                        """
                        SELECT ts
                        FROM (
                            SELECT COALESCE(p.published_at, p.run_at) AS ts
                            FROM publications p
                            JOIN channels c ON c.id = p.channel_id
                            JOIN posts po ON po.id = p.post_id
                            WHERE c.social_account_id = :accountId
                              AND p.network = 'vk'
                              AND p.state = 'succeeded'
                              AND COALESCE(p.published_at, p.run_at) >= :cutoff
                              AND coalesce(po.content_kind, 'post') <> 'story'
                            UNION ALL
                            SELECT COALESCE(r.actual_sent_at, r.slot_at) AS ts
                            FROM vk_grabber_slot_reservations r
                            JOIN publications p ON p.id = r.publication_id AND p.run_at = r.publication_run_at
                            WHERE r.social_account_id = :accountId
                              AND r.state IN ('reserved', 'in_flight', 'consumed', 'unknown_outcome')
                              AND p.state NOT IN ('succeeded', 'cancelled', 'failed_permanent')
                              AND COALESCE(r.actual_sent_at, r.slot_at) >= :cutoff
                        ) w
                        ORDER BY ts ASC
                        """)
                .param("accountId", accountId)
                .param("cutoff", Timestamp.from(cutoff))
                .query((rs, rowNum) -> rs.getTimestamp("ts").toInstant())
                .list();

        Instant lastActualOrUnknown = loadLastActualOrUnknown(accountId);
        Instant lastReserved = jdbc.sql(
                        """
                        SELECT max(r.slot_at)
                        FROM vk_grabber_slot_reservations r
                        JOIN publications p ON p.id = r.publication_id AND p.run_at = r.publication_run_at
                        WHERE r.social_account_id = :accountId
                          AND r.state IN ('reserved', 'in_flight')
                          AND p.state NOT IN ('cancelled', 'failed_permanent')
                        """)
                .param("accountId", accountId)
                .query((rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp(1);
                    return ts == null ? null : ts.toInstant();
                })
                .optional()
                .orElse(null);

        return new VkGrabberSlotPlanner.AccountHistory(
                lastActualOrUnknown, lastReserved, pausedUntil, windowTimestamps);
    }

    private Instant loadLastActualOrUnknown(UUID accountId) {
        return jdbc.sql(
                        """
                        SELECT max(COALESCE(r.actual_sent_at, r.updated_at))
                        FROM vk_grabber_slot_reservations r
                        JOIN publications p ON p.id = r.publication_id AND p.run_at = r.publication_run_at
                        WHERE r.social_account_id = :accountId
                          AND r.state IN ('consumed', 'unknown_outcome')
                          AND p.state NOT IN ('cancelled', 'failed_permanent')
                        """)
                .param("accountId", accountId)
                .query((rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp(1);
                    return ts == null ? null : ts.toInstant();
                })
                .optional()
                .orElse(null);
    }

    private List<Instant> loadConsumedWindowTimestamps(UUID accountId, ZoneId zone, Instant now) {
        Instant cutoff = dualWindowCutoff(now, zone);
        return jdbc.sql(
                        """
                        SELECT ts
                        FROM (
                            SELECT COALESCE(p.published_at, p.run_at) AS ts
                            FROM publications p
                            JOIN channels c ON c.id = p.channel_id
                            JOIN posts po ON po.id = p.post_id
                            WHERE c.social_account_id = :accountId
                              AND p.network = 'vk'
                              AND p.state = 'succeeded'
                              AND COALESCE(p.published_at, p.run_at) >= :cutoff
                              AND coalesce(po.content_kind, 'post') <> 'story'
                            UNION ALL
                            SELECT COALESCE(r.actual_sent_at, r.updated_at) AS ts
                            FROM vk_grabber_slot_reservations r
                            JOIN publications p ON p.id = r.publication_id AND p.run_at = r.publication_run_at
                            WHERE r.social_account_id = :accountId
                              AND r.state IN ('consumed', 'unknown_outcome')
                              AND p.state NOT IN ('succeeded', 'cancelled', 'failed_permanent')
                              AND COALESCE(r.actual_sent_at, r.updated_at) >= :cutoff
                        ) w
                        ORDER BY ts ASC
                        """)
                .param("accountId", accountId)
                .param("cutoff", Timestamp.from(cutoff))
                .query((rs, rowNum) -> rs.getTimestamp("ts").toInstant())
                .list();
    }

    private void shiftReservation(
            UUID reservationId,
            UUID publicationId,
            Instant publicationRunAt,
            Instant nextSlot,
            String reason,
            Instant now) {
        jdbc.sql(
                        """
                        UPDATE vk_grabber_slot_reservations
                        SET slot_at = :slotAt,
                            shift_reason = :reason,
                            updated_at = :now
                        WHERE id = :id AND state = 'reserved'
                        """)
                .param("slotAt", Timestamp.from(nextSlot))
                .param("reason", reason)
                .param("now", Timestamp.from(now))
                .param("id", reservationId)
                .update();
        jdbc.sql(
                        """
                        UPDATE publications
                        SET safe_queue_slot_at = :slotAt,
                            safe_queue_shift_reason = :reason
                        WHERE id = :pubId AND run_at = :runAt
                        """)
                .param("slotAt", Timestamp.from(nextSlot))
                .param("reason", reason)
                .param("pubId", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .update();
    }

    private boolean expireSingleReservation(
            UUID reservationId,
            UUID publicationId,
            Instant publicationRunAt,
            UUID postId,
            Instant now,
            boolean allowInProgress) {
        if (reservationId != null) {
            int resUpdated = jdbc.sql(
                            """
                            UPDATE vk_grabber_slot_reservations
                            SET state = 'expired',
                                in_flight_owner = NULL,
                                in_flight_until = NULL,
                                updated_at = :now
                            WHERE id = :id AND state = 'reserved'
                            """)
                    .param("id", reservationId)
                    .param("now", Timestamp.from(now))
                    .update();
            if (resUpdated == 0) {
                return false;
            }
        }
        int pubUpdated = jdbc.sql(
                        """
                        UPDATE publications
                        SET state = 'cancelled',
                            error_code = :code,
                            error_message = :msg,
                            safe_queue_version = safe_queue_version + 1,
                            safe_queue_expired_hidden_at = :hideAt,
                            locked_by = NULL,
                            locked_until = NULL
                        WHERE id = :pubId AND run_at = :runAt
                          AND state NOT IN ('succeeded', 'cancelled', 'failed_permanent')
                          AND (:allowInProgress OR state <> 'in_progress')
                        """)
                .param("code", VkGrabberQueueConfig.ERROR_GRABBER_EXPIRED)
                .param("msg", VkGrabberQueueConfig.russianReason(VkGrabberQueueConfig.ERROR_GRABBER_EXPIRED))
                .param("hideAt", Timestamp.from(now.plus(VkGrabberQueueConfig.CANCELLED_HIDE_AFTER)))
                .param("pubId", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .param("allowInProgress", allowInProgress)
                .update();
        if (pubUpdated > 0 && postId != null) {
            PostStatusRefresher.refresh(jdbc, postId);
        }
        return pubUpdated > 0;
    }

    private static AccountSettings mapSettings(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp enabledAt = rs.getTimestamp("grabber_safe_queue_enabled_at");
        Timestamp paused = rs.getTimestamp("publish_paused_until");
        return new AccountSettings(
                rs.getObject("id", UUID.class),
                rs.getBoolean("grabber_safe_queue_enabled"),
                enabledAt == null ? null : enabledAt.toInstant(),
                rs.getInt("grabber_daily_limit"),
                rs.getString("timezone"),
                paused == null ? null : paused.toInstant(),
                rs.getString("publish_pause_reason"));
    }

    private record PubRow(String state, long safeQueueVersion, String remotePostId, UUID postId, Instant createdAt) {}

    private record ReservationRow(UUID id, Instant slotAt, long planVersion, String state, Instant expiresAt) {}

    private record InFlightRow(UUID id, UUID publicationId, Instant inFlightUntil) {}

    private record ExpiredRow(
            UUID socialAccountId, UUID reservationId, UUID publicationId, Instant publicationRunAt, UUID postId) {}

    private record FreshnessCandidateRow(
            UUID socialAccountId,
            UUID reservationId,
            Instant resExpiresAt,
            UUID publicationId,
            Instant publicationRunAt,
            UUID postId,
            Instant pubCreatedAt,
            String ruleFreshnessTtl,
            Long ruleFreshnessHours) {}

    private record UnreservedPubRow(UUID id, Instant runAt, UUID postId, Instant createdAt, Instant earliestAt) {}

    private record QueuedExpiry(UUID reservationId, Instant queuedAt, Instant expiresAt) {}

    private record PubCreatedPost(UUID postId, Instant createdAt) {}
}
