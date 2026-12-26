package ru.posts.grabber.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.grabber.config.GrabberConfigSupport;

class GroupStaggerScheduleTest {

    @Test
    void defaultsAreThreeToFiveAndMissingConfigUsesThem() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of());
        assertThat(GroupStaggerSchedule.minMinutes(config)).isEqualTo(3);
        assertThat(GroupStaggerSchedule.maxMinutes(config)).isEqualTo(5);
        assertThat(GroupStaggerSchedule.enabled(config)).isTrue();
    }

    @Test
    void singleGroupKeepsTheBaseTime() {
        Instant base = Instant.parse("2026-11-18T12:00:00Z");
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of());
        assertThat(GroupStaggerSchedule.times(config, base, 1, new Random(1))).containsExactly(base);
    }

    @Test
    void zeroMaximumDisablesStagger() {
        Instant base = Instant.parse("2026-11-18T12:00:00Z");
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "schedule", Map.of("group_stagger_min_minutes", 0, "group_stagger_max_minutes", 0)));
        assertThat(GroupStaggerSchedule.enabled(config)).isFalse();
        assertThat(GroupStaggerSchedule.times(config, base, 3, new Random(1)))
                .containsExactly(base, base, base);
    }

    @Test
    void laterGroupsAreThreeToFiveMinutesApart() {
        Instant base = Instant.parse("2026-11-18T12:00:00Z");
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of());
        List<Instant> slots = GroupStaggerSchedule.times(config, base, 4, new Random(7));
        assertThat(slots.getFirst()).isEqualTo(base);
        for (int i = 1; i < slots.size(); i++) {
            long gap = Duration.between(slots.get(i - 1), slots.get(i)).toMinutes();
            assertThat(gap).isBetween(3L, 5L);
        }
    }

    @Test
    void shuffleChangesWhichGroupGoesFirst() {
        List<UUID> original = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        List<UUID> shuffled = new ArrayList<>(original);
        boolean changed = false;
        for (int seed = 0; seed < 20 && !changed; seed++) {
            shuffled = new ArrayList<>(original);
            Collections.shuffle(shuffled, new Random(seed));
            changed = !shuffled.equals(original);
        }
        assertThat(shuffled).containsExactlyInAnyOrderElementsOf(original);
        assertThat(changed).isTrue();
    }

    @Test
    void slotOutsideTheWorkingWindowMovesToTheNextOpeningAndContinuesFromThere() {
        // 17:58 UTC, window 09:00–18:00. A 3–5 minute gap lands after 18:00.
        Instant base = Instant.parse("2026-11-18T17:58:00Z");
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "schedule",
                Map.of(
                        "enabled", true,
                        "timezone", "UTC",
                        "days_of_week", List.of(1, 2, 3, 4, 5, 6, 7),
                        "hours_from", 9,
                        "hours_to", 18,
                        "group_stagger_min_minutes", 3,
                        "group_stagger_max_minutes", 5)));
        List<Instant> slots = GroupStaggerSchedule.times(config, base, 3, new Random(11));
        assertThat(slots.getFirst()).isEqualTo(base);
        assertThat(slots.get(1)).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
        long gap = Duration.between(slots.get(1), slots.get(2)).toMinutes();
        assertThat(gap).isBetween(3L, 5L);
        assertThat(WorkingWindow.isOpen(config, slots.get(2))).isTrue();
    }
}
