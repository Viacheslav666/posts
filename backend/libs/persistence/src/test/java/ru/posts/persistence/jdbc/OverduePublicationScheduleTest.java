package ru.posts.persistence.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class OverduePublicationScheduleTest {

    @Test
    void consecutiveSlotsAreTenToTwentyMinutesApart() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        List<Instant> slots = OverduePublicationSchedule.slots(8, now, new Random(42));

        assertThat(slots).hasSize(8);
        Instant previous = now;
        for (Instant slot : slots) {
            Duration gap = Duration.between(previous, slot);
            assertThat(gap.toMinutes()).isBetween(10L, 20L);
            previous = slot;
        }
        assertThat(Duration.between(now, slots.getLast()).toMinutes()).isGreaterThanOrEqualTo(80L);
    }

    @Test
    void emptyCountYieldsNoSlots() {
        assertThat(OverduePublicationSchedule.slots(0, Instant.now(), new Random(1)))
                .isEmpty();
    }
}
