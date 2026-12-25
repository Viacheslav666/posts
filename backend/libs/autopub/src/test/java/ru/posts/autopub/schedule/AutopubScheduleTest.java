package ru.posts.autopub.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AutopubScheduleTest {

    @Test
    void dailyMovesToNextDayWhenTimeAlreadyPassed() {
        Instant now = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, ZoneId.of("Europe/Moscow"))
                .toInstant();
        Instant next = AutopubSchedule.nextRun("daily", "09:00", "Europe/Moscow", null, Map.of(), now);
        Instant expected = ZonedDateTime.of(2026, 12, 26, 9, 0, 0, 0, ZoneId.of("Europe/Moscow"))
                .toInstant();
        assertThat(next).isEqualTo(expected);
    }

    @Test
    void intervalAddsMinutes() {
        Instant now = Instant.parse("2026-12-25T10:00:00Z");
        Instant next = AutopubSchedule.nextRun("interval", null, "Europe/Moscow", 30, Map.of(), now);
        assertThat(next).isEqualTo(Instant.parse("2026-12-25T10:30:00Z"));
    }

    @Test
    void cronUsesHourAndMinute() {
        Instant now = ZonedDateTime.of(2026, 12, 25, 8, 0, 0, 0, ZoneId.of("Europe/Moscow"))
                .toInstant();
        Instant next = AutopubSchedule.nextRun("cron", null, "Europe/Moscow", null, Map.of("cron", "15 18 * * *"), now);
        Instant expected = ZonedDateTime.of(2026, 12, 25, 18, 15, 0, 0, ZoneId.of("Europe/Moscow"))
                .toInstant();
        assertThat(next).isEqualTo(expected);
    }
}
