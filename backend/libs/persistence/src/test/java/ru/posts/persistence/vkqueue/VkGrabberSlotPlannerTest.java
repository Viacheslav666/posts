package ru.posts.persistence.vkqueue;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
    void crossingMidnightDoesNotResetGapOrCap() {
        Instant beforeMidnight = Instant.parse("2026-12-31T23:58:00Z");
        List<VkGrabberSlotPlanner.SlotRequest> requests = List.of(
                new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), beforeMidnight, beforeMidnight),
                new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), beforeMidnight, beforeMidnight),
                new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), beforeMidnight, beforeMidnight));

        List<VkGrabberSlotPlanner.PlannedSlot> slots = VkGrabberSlotPlanner.planBatch(
                VkGrabberSlotPlanner.AccountHistory.empty(), requests, beforeMidnight, 2, new Random(11L));

        long gap01 =
                Duration.between(slots.get(0).slotAt(), slots.get(1).slotAt()).toSeconds();
        assertThat(gap01).isBetween(180L, 300L);
        assertThat(slots.get(1).slotAt()).isAfter(Instant.parse("2027-01-01T00:00:00Z"));
        // 3rd delivery still respects sliding 24h cap across midnight!
        assertThat(slots.get(2).slotAt()).isEqualTo(slots.get(0).slotAt().plus(Duration.ofHours(24)));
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
        List<VkGrabberSlotPlanner.SlotRequest> requests = new ArrayList<>(3000);
        for (int i = 0; i < 3000; i++) {
            requests.add(new VkGrabberSlotPlanner.SlotRequest(UUID.randomUUID(), BASE, BASE));
        }

        List<VkGrabberSlotPlanner.PlannedSlot> slots = VkGrabberSlotPlanner.planBatch(
                VkGrabberSlotPlanner.AccountHistory.empty(), requests, BASE, 400, new Random(123L));

        assertThat(slots).hasSize(3000);
        for (int i = 1; i < slots.size(); i++) {
            long gap = Duration.between(slots.get(i - 1).slotAt(), slots.get(i).slotAt())
                    .toSeconds();
            assertThat(gap).isGreaterThanOrEqualTo(180L);
        }
        // Check sliding 24h window never exceeds 400.
        int left = 0;
        for (int right = 0; right < slots.size(); right++) {
            Instant windowStart = slots.get(right).slotAt().minus(Duration.ofHours(24));
            while (left <= right && !slots.get(left).slotAt().isAfter(windowStart)) {
                left++;
            }
            assertThat(right - left + 1).isLessThanOrEqualTo(400);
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
