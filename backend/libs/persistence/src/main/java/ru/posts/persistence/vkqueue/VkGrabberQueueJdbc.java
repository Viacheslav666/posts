package ru.posts.persistence.vkqueue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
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
            int dailyLimit,
            String timezone,
            Instant publishPausedUntil,
            String publishPauseReason) {}

    public record DeliveryRef(UUID publicationId, Instant publicationRunAt, Instant earliestAt) {}

    public record ReservationResult(boolean modeEnabled, List<VkGrabberSlotPlanner.PlannedSlot> planned) {}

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
                        SELECT id, grabber_safe_queue_enabled, grabber_daily_limit, timezone,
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
        Objects.requireNonNull(accountId, "accountId");
        if (dailyLimit < VkGrabberQueueConfig.MIN_DAILY_LIMIT || dailyLimit > VkGrabberQueueConfig.MAX_DAILY_LIMIT) {
            throw new IllegalArgumentException("grabber_daily_limit out of bounds: " + dailyLimit);
        }
        String tz = (timezone == null || timezone.isBlank()) ? VkGrabberQueueConfig.DEFAULT_TIMEZONE : timezone;
        jdbc.sql(
                        """
                        UPDATE social_accounts
                        SET grabber_safe_queue_enabled = :enabled,
                            grabber_daily_limit = :dailyLimit,
                            timezone = :timezone,
                            updated_at = now()
                        WHERE id = :id
                        """)
                .param("enabled", enabled)
                .param("dailyLimit", dailyLimit)
                .param("timezone", tz)
                .param("id", accountId)
                .update();
    }

    /**
     * Atomically plans and reserves slots for a batch of grabber deliveries under the per-account
     * lock. Idempotent: deliveries that already have an active reservation are skipped.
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

        VkGrabberSlotPlanner.AccountHistory history =
                loadAccountHistory(accountId, settings.publishPausedUntil(), clockNow);
        List<VkGrabberSlotPlanner.PlannedSlot> planned =
                VkGrabberSlotPlanner.planBatch(history, toPlan, clockNow, settings.dailyLimit(), rng);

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

        // 3. Check grabber freshness expiry (default PT24H) — with or without an existing reservation.
        Instant effectiveExpiresAt = resOpt.isPresent() && resOpt.get().expiresAt() != null
                ? resOpt.get().expiresAt()
                : (pub.createdAt() == null ? null : pub.createdAt().plus(VkGrabberQueueConfig.DEFAULT_FRESHNESS));
        if (effectiveExpiresAt != null && !clockNow.isBefore(effectiveExpiresAt)) {
            expireSingleReservation(
                    resOpt.map(ReservationRow::id).orElse(null),
                    publicationId,
                    publicationRunAt,
                    pub.postId(),
                    clockNow);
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

        // 6. Check hard 180s minimum gap since last actual send or unknown-outcome attempt.
        Instant lastActualOrUnknown = loadLastActualOrUnknown(accountId);
        List<Instant> consumedWindow = loadConsumedWindowTimestamps(accountId, clockNow);
        if (lastActualOrUnknown != null
                && clockNow.isBefore(lastActualOrUnknown.plusSeconds(VkGrabberQueueConfig.MIN_GAP_SECONDS))) {
            Instant nextSlot = VkGrabberSlotPlanner.nextSlotAfterActual(
                    lastActualOrUnknown, consumedWindow, settings.dailyLimit(), rng);
            resOpt.ifPresent(r -> shiftReservation(
                    r.id(), publicationId, publicationRunAt, nextSlot, VkGrabberQueueConfig.REASON_GAP_WAIT, clockNow));
            return SendPermit.defer(nextSlot, VkGrabberQueueConfig.REASON_GAP_WAIT);
        }

        // 7. Check reserved slot time (do not send before planned slot).
        if (resOpt.isPresent() && clockNow.isBefore(resOpt.get().slotAt())) {
            return SendPermit.defer(resOpt.get().slotAt(), VkGrabberQueueConfig.REASON_WAITING_SLOT);
        }

        // 8. Check sliding 24h cap (now - 24h, now].
        if (consumedWindow.size() >= settings.dailyLimit()) {
            Instant nextAvailable =
                    VkGrabberSlotPlanner.satisfySlidingCap(consumedWindow, clockNow, settings.dailyLimit());
            if (lastActualOrUnknown != null) {
                Instant minGapAt = lastActualOrUnknown.plusSeconds(VkGrabberQueueConfig.MIN_GAP_SECONDS);
                if (nextAvailable.isBefore(minGapAt)) {
                    nextAvailable = minGapAt;
                }
            }
            Instant finalNext = nextAvailable;
            resOpt.ifPresent(r -> shiftReservation(
                    r.id(),
                    publicationId,
                    publicationRunAt,
                    finalNext,
                    VkGrabberQueueConfig.REASON_DAILY_CAP,
                    clockNow));
            return SendPermit.defer(finalNext, VkGrabberQueueConfig.REASON_DAILY_CAP);
        }

        // 9. Grant permit and acquire single in-flight lock.
        Instant lockedUntil = clockNow.plus(ttl);
        UUID reservationId;
        long newPlanVersion;
        if (resOpt.isPresent()) {
            reservationId = resOpt.get().id();
            newPlanVersion = resOpt.get().planVersion() + 1;
            jdbc.sql(
                            """
                            UPDATE vk_grabber_slot_reservations
                            SET state = 'in_flight',
                                in_flight_owner = :owner,
                                in_flight_until = :until,
                                plan_version = :ver,
                                updated_at = :now
                            WHERE id = :id
                            """)
                    .param("owner", ownerId == null ? "publisher" : ownerId)
                    .param("until", Timestamp.from(lockedUntil))
                    .param("ver", newPlanVersion)
                    .param("now", Timestamp.from(clockNow))
                    .param("id", reservationId)
                    .update();
        } else {
            reservationId = UuidV7.generate();
            newPlanVersion = 1L;
            jdbc.sql(
                            """
                            INSERT INTO vk_grabber_slot_reservations (
                                id, social_account_id, publication_id, publication_run_at,
                                slot_at, plan_version, state, in_flight_owner, in_flight_until,
                                queued_at, expires_at, created_at, updated_at
                            ) VALUES (
                                :id, :accountId, :pubId, :pubRunAt,
                                :slotAt, 1, 'in_flight', :owner, :until,
                                :now, :expiresAt, :now, :now
                            )
                            """)
                    .param("id", reservationId)
                    .param("accountId", accountId)
                    .param("pubId", publicationId)
                    .param("pubRunAt", Timestamp.from(publicationRunAt))
                    .param("slotAt", Timestamp.from(clockNow))
                    .param("owner", ownerId == null ? "publisher" : ownerId)
                    .param("until", Timestamp.from(lockedUntil))
                    .param("now", Timestamp.from(clockNow))
                    .param("expiresAt", Timestamp.from(clockNow.plus(VkGrabberQueueConfig.DEFAULT_FRESHNESS)))
                    .update();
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
                        WHERE id = :id AND state IN ('in_flight', 'unknown_outcome', 'reserved')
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

    /** Releases an in-flight slot after an explicit refusal (does NOT consume budget). */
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
     * Cancels a delivery's active reservation and bumps {@code publications.safe_queue_version} so
     * any stale worker exits without calling VK. Optionally marks cancelled grabber posts for soft
     * hiding after 24 hours.
     */
    @Transactional
    public int cancelReservation(UUID publicationId, Instant publicationRunAt, Instant now, boolean hideAfter24h) {
        Instant ts = now == null ? Instant.now() : now;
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
     * Reschedules an active reservation to a new slot and bumps {@code safe_queue_version} so any
     * stale worker holding an older version exits without sending.
     */
    @Transactional
    public boolean rescheduleReservation(
            UUID publicationId, Instant publicationRunAt, Instant newSlotAt, String reason, Instant now) {
        Instant ts = now == null ? Instant.now() : now;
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
     * Sweeps grabber reservations whose freshness TTL ({@code expires_at}) has elapsed, cancelling
     * only grabber/rss publications with {@code grabber_expired} and scheduling soft-hide in 24h.
     * Manual posts are never affected.
     */
    @Transactional
    public int expireStaleGrabberReservations(Instant now) {
        Instant ts = now == null ? Instant.now() : now;
        List<ExpiredRow> expired = jdbc.sql(
                        """
                        SELECT r.id, r.publication_id, r.publication_run_at, p.post_id
                        FROM vk_grabber_slot_reservations r
                        JOIN publications p ON p.id = r.publication_id AND p.run_at = r.publication_run_at
                        JOIN posts po ON po.id = p.post_id
                        WHERE r.state = 'reserved'
                          AND r.expires_at IS NOT NULL
                          AND r.expires_at <= :now
                          AND po.source_type IN ('grabber', 'rss')
                          AND p.state NOT IN ('succeeded', 'cancelled')
                        """)
                .param("now", Timestamp.from(ts))
                .query((rs, rowNum) -> new ExpiredRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("publication_id", UUID.class),
                        rs.getTimestamp("publication_run_at").toInstant(),
                        rs.getObject("post_id", UUID.class)))
                .list();
        for (ExpiredRow row : expired) {
            expireSingleReservation(row.reservationId(), row.publicationId(), row.publicationRunAt(), row.postId(), ts);
        }
        return expired.size();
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

    /**
     * Replans pending/retryable grabber deliveries for an account after a pause or reconnect,
     * spacing them one slot at a time (180-300 s, sliding 24h cap) starting no earlier than
     * {@code earliestAt}. Never touches other accounts and never rewrites {@code publications.run_at}.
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

        // Cancel/release existing 'reserved' rows for these publications so they get clean replanned slots.
        List<UUID> pubIds =
                deliveries.stream().map(DeliveryRef::publicationId).distinct().toList();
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

        VkGrabberSlotPlanner.AccountHistory history =
                loadAccountHistory(accountId, settings.publishPausedUntil(), clockNow);
        List<VkGrabberSlotPlanner.SlotRequest> reqs = deliveries.stream()
                .map(d -> new VkGrabberSlotPlanner.SlotRequest(
                        d.publicationId(),
                        d.publicationRunAt(),
                        d.earliestAt() != null && d.earliestAt().isAfter(baseEarliest) ? d.earliestAt() : baseEarliest))
                .toList();
        List<VkGrabberSlotPlanner.PlannedSlot> planned =
                VkGrabberSlotPlanner.planBatch(history, reqs, baseEarliest, settings.dailyLimit(), rng);

        int count = 0;
        for (VkGrabberSlotPlanner.PlannedSlot slot : planned) {
            Instant pubCreatedAt = jdbc.sql("SELECT created_at FROM publications WHERE id = :id AND run_at = :runAt")
                    .param("id", slot.publicationId())
                    .param("runAt", Timestamp.from(slot.publicationRunAt()))
                    .query((rs, rowNum) -> {
                        Timestamp ts = rs.getTimestamp(1);
                        return ts == null ? clockNow : ts.toInstant();
                    })
                    .optional()
                    .orElse(clockNow);
            Instant expiresAt = pubCreatedAt.plus(VkGrabberQueueConfig.DEFAULT_FRESHNESS);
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
                    .param("queuedAt", Timestamp.from(pubCreatedAt))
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

    private Optional<AccountSettings> lockAccount(UUID accountId) {
        return jdbc.sql(
                        """
                        SELECT id, grabber_safe_queue_enabled, grabber_daily_limit, timezone,
                               publish_paused_until, publish_pause_reason
                        FROM social_accounts
                        WHERE id = :id
                        FOR UPDATE
                        """)
                .param("id", accountId)
                .query((rs, rowNum) -> mapSettings(rs))
                .optional();
    }

    private VkGrabberSlotPlanner.AccountHistory loadAccountHistory(UUID accountId, Instant pausedUntil, Instant now) {
        Instant cutoff = now.minus(VkGrabberQueueConfig.SLIDING_WINDOW);
        List<Instant> windowTimestamps = jdbc.sql(
                        """
                        SELECT COALESCE(actual_sent_at, slot_at) AS ts
                        FROM vk_grabber_slot_reservations
                        WHERE social_account_id = :accountId
                          AND state IN ('reserved', 'in_flight', 'consumed', 'unknown_outcome')
                          AND COALESCE(actual_sent_at, slot_at) > :cutoff
                        ORDER BY ts ASC
                        """)
                .param("accountId", accountId)
                .param("cutoff", Timestamp.from(cutoff))
                .query((rs, rowNum) -> rs.getTimestamp("ts").toInstant())
                .list();

        Instant lastActualOrUnknown = loadLastActualOrUnknown(accountId);
        Instant lastReserved = jdbc.sql(
                        """
                        SELECT max(slot_at)
                        FROM vk_grabber_slot_reservations
                        WHERE social_account_id = :accountId
                          AND state IN ('reserved', 'in_flight')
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
                        SELECT max(COALESCE(actual_sent_at, updated_at))
                        FROM vk_grabber_slot_reservations
                        WHERE social_account_id = :accountId
                          AND state IN ('consumed', 'unknown_outcome')
                        """)
                .param("accountId", accountId)
                .query((rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp(1);
                    return ts == null ? null : ts.toInstant();
                })
                .optional()
                .orElse(null);
    }

    private List<Instant> loadConsumedWindowTimestamps(UUID accountId, Instant now) {
        Instant cutoff = now.minus(VkGrabberQueueConfig.SLIDING_WINDOW);
        return jdbc.sql(
                        """
                        SELECT COALESCE(actual_sent_at, updated_at) AS ts
                        FROM vk_grabber_slot_reservations
                        WHERE social_account_id = :accountId
                          AND state IN ('consumed', 'unknown_outcome')
                          AND COALESCE(actual_sent_at, updated_at) > :cutoff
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

    private void expireSingleReservation(
            UUID reservationId, UUID publicationId, Instant publicationRunAt, UUID postId, Instant now) {
        if (reservationId != null) {
            jdbc.sql(
                            """
                        UPDATE vk_grabber_slot_reservations
                        SET state = 'expired',
                            in_flight_owner = NULL,
                            in_flight_until = NULL,
                            updated_at = :now
                        WHERE id = :id AND state IN ('reserved', 'in_flight')
                        """)
                    .param("id", reservationId)
                    .param("now", Timestamp.from(now))
                    .update();
        }
        jdbc.sql(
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
                          AND state NOT IN ('succeeded', 'cancelled')
                        """)
                .param("code", VkGrabberQueueConfig.ERROR_GRABBER_EXPIRED)
                .param("msg", VkGrabberQueueConfig.russianReason(VkGrabberQueueConfig.ERROR_GRABBER_EXPIRED))
                .param("hideAt", Timestamp.from(now.plus(VkGrabberQueueConfig.CANCELLED_HIDE_AFTER)))
                .param("pubId", publicationId)
                .param("runAt", Timestamp.from(publicationRunAt))
                .update();
        if (postId != null) {
            PostStatusRefresher.refresh(jdbc, postId);
        }
    }

    private static AccountSettings mapSettings(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp paused = rs.getTimestamp("publish_paused_until");
        return new AccountSettings(
                rs.getObject("id", UUID.class),
                rs.getBoolean("grabber_safe_queue_enabled"),
                rs.getInt("grabber_daily_limit"),
                rs.getString("timezone"),
                paused == null ? null : paused.toInstant(),
                rs.getString("publish_pause_reason"));
    }

    private record PubRow(String state, long safeQueueVersion, String remotePostId, UUID postId, Instant createdAt) {}

    private record ReservationRow(UUID id, Instant slotAt, long planVersion, String state, Instant expiresAt) {}

    private record InFlightRow(UUID id, UUID publicationId, Instant inFlightUntil) {}

    private record ExpiredRow(UUID reservationId, UUID publicationId, Instant publicationRunAt, UUID postId) {}
}
