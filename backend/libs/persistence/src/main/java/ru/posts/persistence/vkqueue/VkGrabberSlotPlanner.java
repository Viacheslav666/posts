package ru.posts.persistence.vkqueue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

/**
 * Pure, deterministic batch slot planner for VK grabber wall posts of a single social account.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Consecutive grabber wall posts are spaced by a random gap of 180..300 seconds (inclusive),
 *       chosen once per slot.
 *   <li>No send earlier than 180 seconds after {@code lastActualOrUnknownAt}.
 *   <li>At most {@code dailyLimit} grabber posts in any sliding 24-hour window {@code (t - 24h, t]}.
 *   <li>No time-of-day restriction (publishes day and night).
 *   <li>Batch planning in O(N log N) without per-group DB queries.
 * </ul>
 */
public final class VkGrabberSlotPlanner {

    private VkGrabberSlotPlanner() {}

    public record SlotRequest(UUID publicationId, Instant publicationRunAt, Instant earliestAt) {
        public SlotRequest {
            Objects.requireNonNull(publicationId, "publicationId");
            Objects.requireNonNull(publicationRunAt, "publicationRunAt");
            Objects.requireNonNull(earliestAt, "earliestAt");
        }
    }

    public record AccountHistory(
            Instant lastActualOrUnknownAt,
            Instant lastReservedSlotAt,
            Instant pausedUntil,
            List<Instant> windowTimestamps) {

        public AccountHistory {
            windowTimestamps = windowTimestamps == null ? List.of() : List.copyOf(windowTimestamps);
        }

        public static AccountHistory empty() {
            return new AccountHistory(null, null, null, List.of());
        }
    }

    public record PlannedSlot(UUID publicationId, Instant publicationRunAt, Instant slotAt, String shiftReason) {}

    /** Uniform random integer in [180, 300] inclusive. */
    public static int nextGapSeconds(Random random) {
        Random rng = random == null ? new Random() : random;
        return VkGrabberQueueConfig.MIN_GAP_SECONDS
                + rng.nextInt(VkGrabberQueueConfig.MAX_GAP_SECONDS - VkGrabberQueueConfig.MIN_GAP_SECONDS + 1);
    }

    /**
     * Computes the exact next available instant that satisfies the sliding 24h cap {@code (t - 24h, t]}
     * given a sorted list of existing timestamps and {@code candidate}.
     */
    public static Instant satisfySlidingCap(List<Instant> sortedTimestamps, Instant candidate, int dailyLimit) {
        if (dailyLimit <= 0) {
            throw new IllegalArgumentException("dailyLimit must be positive");
        }
        Instant cursor = candidate;
        // Drop timestamps <= cursor - 24h via binary search; if remaining in (cursor-24h, cursor] >= dailyLimit,
        // advance cursor to the oldest timestamp that must leave the window + 24h.
        for (int guard = 0; guard < 100_000; guard++) {
            Instant windowStart = cursor.minus(VkGrabberQueueConfig.SLIDING_WINDOW);
            int firstInWindow = upperBound(sortedTimestamps, windowStart);
            int endInWindow = upperBound(sortedTimestamps, cursor);
            int countInWindow = endInWindow - firstInWindow;
            if (countInWindow < dailyLimit) {
                return cursor;
            }
            // The (endInWindow - dailyLimit)-th timestamp must fall outside (newCursor - 24h, newCursor],
            // so newCursor >= sortedTimestamps.get(endInWindow - dailyLimit) + 24h.
            Instant mustExpire = sortedTimestamps.get(endInWindow - dailyLimit);
            Instant next = mustExpire.plus(VkGrabberQueueConfig.SLIDING_WINDOW);
            cursor = next.isAfter(cursor) ? next : cursor.plusSeconds(1);
        }
        throw new IllegalStateException("Sliding 24h cap search exceeded guard limit");
    }

    /**
     * Plans slots for a batch of grabber deliveries belonging to one VK account.
     */
    public static List<PlannedSlot> planBatch(
            AccountHistory history, List<SlotRequest> requests, Instant now, int dailyLimit, Random random) {
        Objects.requireNonNull(history, "history");
        Objects.requireNonNull(requests, "requests");
        Objects.requireNonNull(now, "now");
        if (requests.isEmpty()) {
            return List.of();
        }
        if (dailyLimit < VkGrabberQueueConfig.MIN_DAILY_LIMIT) {
            throw new IllegalArgumentException("dailyLimit must be >= " + VkGrabberQueueConfig.MIN_DAILY_LIMIT);
        }
        Random rng = random == null ? new Random() : random;

        List<Instant> timeline = new ArrayList<>(history.windowTimestamps().size() + requests.size());
        timeline.addAll(history.windowTimestamps());
        timeline.sort(Comparator.naturalOrder());

        Instant prevSlot = max(history.lastActualOrUnknownAt(), history.lastReservedSlotAt());
        Instant pausedUntil = history.pausedUntil();

        List<PlannedSlot> planned = new ArrayList<>(requests.size());
        for (SlotRequest req : requests) {
            Instant cursor = max(req.earliestAt(), now);
            String reason = null;

            if (pausedUntil != null && pausedUntil.isAfter(cursor)) {
                cursor = pausedUntil;
                reason = VkGrabberQueueConfig.REASON_ACCOUNT_PAUSED;
            }

            if (prevSlot != null) {
                int gap = nextGapSeconds(rng);
                Instant afterPrev = prevSlot.plusSeconds(gap);
                if (afterPrev.isAfter(cursor)) {
                    cursor = afterPrev;
                    if (reason == null) {
                        reason = VkGrabberQueueConfig.REASON_GAP_WAIT;
                    }
                }
            }

            Instant afterCap = satisfySlidingCap(timeline, cursor, dailyLimit);
            if (afterCap.isAfter(cursor)) {
                cursor = afterCap;
                reason = VkGrabberQueueConfig.REASON_DAILY_CAP;
            }

            // Re-verify gap against prevSlot in case cap moved cursor earlier/equal (cannot happen, but defensive).
            if (prevSlot != null) {
                Instant minAfterPrev = prevSlot.plusSeconds(VkGrabberQueueConfig.MIN_GAP_SECONDS);
                if (cursor.isBefore(minAfterPrev)) {
                    cursor = minAfterPrev;
                }
            }

            insertSorted(timeline, cursor);
            prevSlot = cursor;
            planned.add(new PlannedSlot(req.publicationId(), req.publicationRunAt(), cursor, reason));
        }
        return planned;
    }

    /**
     * Recomputes the next valid slot after an actual send (or unknown-outcome attempt), preventing
     * catch-up bursts after delays.
     */
    public static Instant nextSlotAfterActual(
            Instant referenceAt, List<Instant> sortedWindowTimestamps, int dailyLimit, Random random) {
        int gap = nextGapSeconds(random);
        Instant candidate = referenceAt.plusSeconds(gap);
        return satisfySlidingCap(sortedWindowTimestamps, candidate, dailyLimit);
    }

    private static Instant max(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isAfter(b) ? a : b;
    }

    /** First index where list.get(i) > target. */
    private static int upperBound(List<Instant> sorted, Instant target) {
        int lo = 0;
        int hi = sorted.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (!sorted.get(mid).isAfter(target)) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static void insertSorted(List<Instant> sorted, Instant value) {
        int pos = upperBound(sorted, value);
        sorted.add(pos, value);
    }
}
