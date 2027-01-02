package ru.posts.persistence.vkqueue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
 *   <li>At most {@code dailyLimit} total VK wall posts in BOTH:
 *       (a) any sliding 24-hour window {@code (t - 24h, t]} AND
 *       (b) the calendar day {@code [00:00, 24:00)} in the account's {@link ZoneId}.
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
        for (int guard = 0; guard < 100_000; guard++) {
            Instant windowStart = cursor.minus(VkGrabberQueueConfig.SLIDING_WINDOW);
            int firstInWindow = upperBound(sortedTimestamps, windowStart);
            int endInWindow = upperBound(sortedTimestamps, cursor);
            int countInWindow = endInWindow - firstInWindow;
            if (countInWindow < dailyLimit) {
                return cursor;
            }
            Instant mustExpire = sortedTimestamps.get(endInWindow - dailyLimit);
            Instant next = mustExpire.plus(VkGrabberQueueConfig.SLIDING_WINDOW);
            cursor = next.isAfter(cursor) ? next : cursor.plusSeconds(1);
        }
        throw new IllegalStateException("Sliding 24h cap search exceeded guard limit");
    }

    /**
     * Computes the exact next available instant that satisfies BOTH:
     * <ol>
     *   <li>Sliding 24-hour cap {@code (t - 24h, t]} &lt; {@code dailyLimit}
     *   <li>Calendar day cap {@code [00:00, 24:00)} in {@code zone} &lt; {@code dailyLimit}
     * </ol>
     */
    public static Instant satisfyDualCap(
            List<Instant> sortedTimestamps, Instant candidate, int dailyLimit, ZoneId zone) {
        if (dailyLimit <= 0) {
            throw new IllegalArgumentException("dailyLimit must be positive");
        }
        ZoneId effectiveZone = zone == null ? ZoneId.of(VkGrabberQueueConfig.DEFAULT_TIMEZONE) : zone;
        Instant cursor = candidate;
        for (int guard = 0; guard < 100_000; guard++) {
            // 1. Sliding 24h window: (cursor - 24h, cursor]
            Instant windowStart = cursor.minus(VkGrabberQueueConfig.SLIDING_WINDOW);
            int firstInSliding = upperBound(sortedTimestamps, windowStart);
            int endInSliding = upperBound(sortedTimestamps, cursor);
            int slidingCount = endInSliding - firstInSliding;
            Instant slidingNext = null;
            if (slidingCount >= dailyLimit) {
                Instant mustExpire = sortedTimestamps.get(endInSliding - dailyLimit);
                Instant next = mustExpire.plus(VkGrabberQueueConfig.SLIDING_WINDOW);
                slidingNext = next.isAfter(cursor) ? next : cursor.plusSeconds(1);
            }

            // 2. Calendar day window in account's timezone: [00:00, 24:00)
            LocalDate day = cursor.atZone(effectiveZone).toLocalDate();
            Instant dayStart = day.atStartOfDay(effectiveZone).toInstant();
            Instant nextDayStart = day.plusDays(1).atStartOfDay(effectiveZone).toInstant();
            int firstInDay = lowerBound(sortedTimestamps, dayStart);
            int endInDay = lowerBound(sortedTimestamps, nextDayStart);
            int dayCount = endInDay - firstInDay;
            Instant dayNext = null;
            if (dayCount >= dailyLimit) {
                dayNext = nextDayStart.isAfter(cursor) ? nextDayStart : cursor.plusSeconds(1);
            }

            if (slidingNext == null && dayNext == null) {
                return cursor;
            }
            cursor = max(slidingNext, dayNext);
        }
        throw new IllegalStateException("Dual cap search exceeded guard limit");
    }

    /**
     * Plans slots for a batch of grabber deliveries belonging to one VK account using the default timezone.
     */
    public static List<PlannedSlot> planBatch(
            AccountHistory history, List<SlotRequest> requests, Instant now, int dailyLimit, Random random) {
        return planBatch(history, requests, now, dailyLimit, ZoneId.of(VkGrabberQueueConfig.DEFAULT_TIMEZONE), random);
    }

    /**
     * Plans slots for a batch of grabber deliveries belonging to one VK account in the given timezone.
     */
    public static List<PlannedSlot> planBatch(
            AccountHistory history,
            List<SlotRequest> requests,
            Instant now,
            int dailyLimit,
            ZoneId zone,
            Random random) {
        Objects.requireNonNull(history, "history");
        Objects.requireNonNull(requests, "requests");
        Objects.requireNonNull(now, "now");
        if (requests.isEmpty()) {
            return List.of();
        }
        if (dailyLimit < VkGrabberQueueConfig.MIN_DAILY_LIMIT) {
            throw new IllegalArgumentException("dailyLimit must be >= " + VkGrabberQueueConfig.MIN_DAILY_LIMIT);
        }
        ZoneId effectiveZone = zone == null ? ZoneId.of(VkGrabberQueueConfig.DEFAULT_TIMEZONE) : zone;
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

            Instant afterCap = satisfyDualCap(timeline, cursor, dailyLimit, effectiveZone);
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
     * catch-up bursts after delays, using the default timezone.
     */
    public static Instant nextSlotAfterActual(
            Instant referenceAt, List<Instant> sortedWindowTimestamps, int dailyLimit, Random random) {
        return nextSlotAfterActual(
                referenceAt,
                sortedWindowTimestamps,
                dailyLimit,
                ZoneId.of(VkGrabberQueueConfig.DEFAULT_TIMEZONE),
                random);
    }

    /**
     * Recomputes the next valid slot after an actual send (or unknown-outcome attempt), preventing
     * catch-up bursts after delays, enforcing both sliding 24h and calendar-day caps in {@code zone}.
     */
    public static Instant nextSlotAfterActual(
            Instant referenceAt, List<Instant> sortedWindowTimestamps, int dailyLimit, ZoneId zone, Random random) {
        int gap = nextGapSeconds(random);
        Instant candidate = referenceAt.plusSeconds(gap);
        return satisfyDualCap(sortedWindowTimestamps, candidate, dailyLimit, zone);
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

    /** First index where list.get(i) >= target. */
    private static int lowerBound(List<Instant> sorted, Instant target) {
        int lo = 0;
        int hi = sorted.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted.get(mid).isBefore(target)) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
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
