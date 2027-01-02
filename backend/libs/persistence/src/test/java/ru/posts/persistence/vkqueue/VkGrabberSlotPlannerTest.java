package ru.posts.persistence.vkqueue;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VkGrabberSlotPlannerTest {

    private static final Instant BASE = Instant.parse("2026-12-31T08:00:00Z");

    @Test
    void thirtyDeliveriesHaveRandomGapsBetween180And300Seconds() {
        List<VkGrabberSlotPlanner.SlotRequest> requests = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            requests.add(new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), BASE, BASE));
        }

        List<VkGrabberSlotPlanner.PlannedSlot> slots = VkGrabberSlotPlanner.planBatch(
                VkGrabberSlotPlanner.AccountHistory.empty(), requests, BASE, 400, new Random(42L));

        assertThat(slots).hasSize(30);
        assertThat(slots.getFirst().slotAt()).isEqualTo(BASE);

        Set<Long> distinctGaps = new HashSet<>();
        for (int i = 1; i < slots.size(); i++) {
            long gap = Duration.between(slots.get(i - 1).slotAt(), slots.get(i).slotAt())
                    .toSeconds();
            assertThat(gap)
                    .as("gap between slot %d and %d", i - 1, i)
                    .isBetween(
                            (long) VkGrabberQueueConfig.MIN_GAP_SECONDS, (long) VkGrabberQueueConfig.MAX_GAP_SECONDS);
            distinctGaps.add(gap);
        }
        // Random gaps, not an evenly-spread fixed schedule.
        assertThat(distinctGaps.size()).isGreaterThan(5);
    }

    @Test
    void sliding24hCapDelaysSixthDeliveryUntilFirstLeavesWindow() {
        List<VkGrabberSlotPlanner.SlotRequest> requests = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            requests.add(new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), BASE, BASE));
        }

        List<VkGrabberSlotPlanner.PlannedSlot> slots = VkGrabberSlotPlanner.planBatch(
                VkGrabberSlotPlanner.AccountHistory.empty(), requests, BASE, 5, new Random(7L));

        assertThat(slots).hasSize(6);
        Instant first = slots.get(0).slotAt();
        Instant sixth = slots.get(5).slotAt();
        assertThat(sixth).isEqualTo(first.plus(Duration.ofHours(24)));
        assertThat(slots.get(5).shiftReason()).isEqualTo(VkGrabberQueueConfig.REASON_DAILY_CAP);
    }

    @Test
    void crossingMidnightDoesNotResetGapOrSlidingCap() {
        Instant beforeMidnight = Instant.parse("2026-12-31T23:58:00Z");
        List<VkGrabberSlotPlanner.SlotRequest> requests = List.of(
                new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), beforeMidnight, beforeMidnight),
                new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), beforeMidnight, beforeMidnight),
                new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), beforeMidnight, beforeMidnight));

        List<VkGrabberSlotPlanner.PlannedSlot> slots = VkGrabberSlotPlanner.planBatch(
                VkGrabberSlotPlanner.AccountHistory.empty(),
                requests,
                beforeMidnight,
                2,
                ZoneId.of("UTC"),
                new Random(11L));

        long gap01 =
                Duration.between(slots.get(0).slotAt(), slots.get(1).slotAt()).toSeconds();
        assertThat(gap01).isBetween(180L, 300L);
        assertThat(slots.get(1).slotAt()).isAfter(Instant.parse("2027-01-01T00:00:00Z"));
        // 3rd delivery still respects sliding 24h cap across midnight!
        assertThat(slots.get(2).slotAt()).isEqualTo(slots.get(0).slotAt().plus(Duration.ofHours(24)));
    }

    @Test
    void calendarDayCapResetsAtAccountTimezoneMidnightWhileSliding24hStillHolds() {
        ZoneId samara = ZoneId.of("Europe/Samara"); // UTC+4, no DST
        // 22:00 and 23:00 on 2027-01-02 in Samara = 18:00Z and 19:00Z
        Instant p1 = Instant.parse("2027-01-02T18:00:00Z");
        Instant p2 = Instant.parse("2027-01-02T19:00:00Z");
        List<Instant> history = List.of(p1, p2);

        // At 00:05 Samara on 2027-01-03 (20:05Z), calendar day 2027-01-03 has 0 posts,
        // but sliding 24h window still has 2 -> must wait until p1 + 24h (18:00Z = 22:00 Samara).
        Instant afterMidnightSamara = Instant.parse("2027-01-02T20:05:00Z");
        Instant next = VkGrabberSlotPlanner.satisfyDualCap(history, afterMidnightSamara, 2, samara);
        assertThat(next).isEqualTo(p1.plus(Duration.ofHours(24)));
    }

    @Test
    void calendarDayCapHoldsEvenWhenSliding24hHasRoom() {
        ZoneId samara = ZoneId.of("Europe/Samara"); // UTC+4
        // Two future slots already planned later on 2027-01-02 Samara (14:00 and 15:00 Samara = 10:00Z, 11:00Z)
        List<Instant> timeline = List.of(Instant.parse("2027-01-02T10:00:00Z"), Instant.parse("2027-01-02T11:00:00Z"));
        // Candidate at 08:00 Samara (04:00Z): sliding 24h has 0 posts, but calendar day 2027-01-02 has 2!
        Instant candidate = Instant.parse("2027-01-02T04:00:00Z");
        assertThat(VkGrabberSlotPlanner.satisfySlidingCap(timeline, candidate, 2))
                .isEqualTo(candidate);
        Instant next = VkGrabberSlotPlanner.satisfyDualCap(timeline, candidate, 2, samara);
        // Calendar day pushes past 2027-01-02T20:00Z (00:00 Samara Jan 3), and then sliding 24h holds until 10:00Z +
        // 24h
        assertThat(next).isEqualTo(Instant.parse("2027-01-03T10:00:00Z"));
    }

    @Test
    void calendarDayCapHandles25HourDstFallBackDayAndDifferentTimezones() {
        ZoneId newYork = ZoneId.of("America/New_York");
        // 2026-11-01 is a 25-hour fall-back day in America/New_York (00:00 EDT = 04:00Z, next midnight 00:00 EST =
        // 05:00Z)
        Instant p1 = Instant.parse("2026-11-01T04:10:00Z"); // 00:10 EDT on Nov 1
        Instant p2 = Instant.parse("2026-11-01T04:20:00Z"); // 00:20 EDT on Nov 1
        // 23:30 EST on Nov 1 = 2026-11-02T04:30:00Z (more than 24h after both p1 and p2!)
        Instant lateSameDay = Instant.parse("2026-11-02T04:30:00Z");
        // Sliding 24h has 0 posts, but calendar day 2026-11-01 still has 2 -> blocked until 00:00 EST Nov 2 (05:00Z)!
        Instant nextNy = VkGrabberSlotPlanner.satisfyDualCap(List.of(p1, p2), lateSameDay, 2, newYork);
        assertThat(nextNy).isEqualTo(Instant.parse("2026-11-02T05:00:00Z"));

        // In UTC, 2026-11-02T04:30:00Z is already a new calendar day (Nov 2) AND >24h after p1/p2 -> allowed
        // immediately!
        Instant nextUtc = VkGrabberSlotPlanner.satisfyDualCap(List.of(p1, p2), lateSameDay, 2, ZoneId.of("UTC"));
        assertThat(nextUtc).isEqualTo(lateSameDay);
    }

    @Test
    void delayedActualSendPreventsCatchUpBurst() {
        Instant delayedActual = BASE.plus(Duration.ofMinutes(20));
        Instant next =
                VkGrabberSlotPlanner.nextSlotAfterActual(delayedActual, List.of(delayedActual), 400, new Random(99L));
        long gap = Duration.between(delayedActual, next).toSeconds();
        assertThat(gap).isBetween(180L, 300L);
    }

    @Test
    void batchPlanning3000DeliveriesPreservesAllInvariants() {
        ZoneId samara = ZoneId.of("Europe/Samara");
        List<VkGrabberSlotPlanner.SlotRequest> requests = new ArrayList<>(3000);
        for (int i = 0; i < 3000; i++) {
            requests.add(new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), BASE, BASE));
        }

        List<VkGrabberSlotPlanner.PlannedSlot> slots = VkGrabberSlotPlanner.planBatch(
                VkGrabberSlotPlanner.AccountHistory.empty(), requests, BASE, 400, samara, new Random(123L));

        assertThat(slots).hasSize(3000);
        for (int i = 1; i < slots.size(); i++) {
            long gap = Duration.between(slots.get(i - 1).slotAt(), slots.get(i).slotAt())
                    .toSeconds();
            assertThat(gap).isGreaterThanOrEqualTo(180L);
        }
        // Check sliding 24h window never exceeds 400.
        int left = 0;
        Map<LocalDate, Integer> perCalendarDay = new HashMap<>();
        for (int right = 0; right < slots.size(); right++) {
            Instant slotAt = slots.get(right).slotAt();
            Instant windowStart = slotAt.minus(Duration.ofHours(24));
            while (left <= right && !slots.get(left).slotAt().isAfter(windowStart)) {
                left++;
            }
            assertThat(right - left + 1).isLessThanOrEqualTo(400);
            LocalDate day = slotAt.atZone(samara).toLocalDate();
            int dayCount = perCalendarDay.merge(day, 1, Integer::sum);
            assertThat(dayCount).as("calendar day %s count", day).isLessThanOrEqualTo(400);
        }
    }

    @Test
    void scopePredicateAppliesOnlyToVkGrabberAndRssWallPosts() {
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("vk", "post", "grabber"))
                .isTrue();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("vk", "post", "rss")).isTrue();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("vk", null, "grabber")).isTrue();

        assertThat(VkGrabberQueueConfig.isGrabberVkWall("vk", "post", "manual")).isFalse();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("vk", "post", "crosspost"))
                .isFalse();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("vk", "post", "autopub"))
                .isFalse();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("vk", "story", "grabber"))
                .isFalse();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("tg", "post", "grabber"))
                .isFalse();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("ok", "post", "grabber"))
                .isFalse();
        assertThat(VkGrabberQueueConfig.isGrabberVkWall("max", "post", "grabber"))
                .isFalse();
    }
}
