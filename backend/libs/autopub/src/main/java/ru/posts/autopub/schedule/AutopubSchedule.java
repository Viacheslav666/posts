package ru.posts.autopub.schedule;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;

/** Computes the next run instant for daily, interval and simple cron schedules. */
public final class AutopubSchedule {

    private AutopubSchedule() {}

    public static Instant nextRun(
            String scheduleType,
            String scheduleTime,
            String timezone,
            Integer intervalMinutes,
            Map<String, Object> config,
            Instant now) {
        String type = scheduleType == null ? "daily" : scheduleType.toLowerCase(Locale.ROOT);
        ZoneId zone = zoneOf(timezone);
        Instant clock = now == null ? Instant.now() : now;
        return switch (type) {
            case "interval" -> clock.plusSeconds(Math.max(5, intervalMinutes == null ? 60 : intervalMinutes) * 60L);
            case "cron" -> nextCron(config, zone, clock);
            default -> nextDaily(scheduleTime, zone, clock);
        };
    }

    public static Instant nextDaily(String scheduleTime, ZoneId zone, Instant now) {
        LocalTime time = parseTime(scheduleTime);
        ZonedDateTime zoned = now.atZone(zone);
        ZonedDateTime candidate = ZonedDateTime.of(zoned.toLocalDate(), time, zone);
        if (!candidate.toInstant().isAfter(now)) {
            candidate = ZonedDateTime.of(zoned.toLocalDate().plusDays(1), time, zone);
        }
        return candidate.toInstant();
    }

    private static Instant nextCron(Map<String, Object> config, ZoneId zone, Instant now) {
        String expr = config == null ? null : stringVal(config.get("cron"));
        if (expr == null || expr.isBlank()) {
            return nextDaily("09:00", zone, now);
        }
        String[] parts = expr.trim().split("\\s+");
        if (parts.length < 2) {
            return nextDaily("09:00", zone, now);
        }
        int minute = parseCronField(parts[0], 0, 59, 0);
        int hour = parseCronField(parts[1], 0, 23, 9);
        return nextDaily(String.format("%02d:%02d", hour, minute), zone, now);
    }

    private static int parseCronField(String raw, int min, int max, int fallback) {
        if (raw == null || "*".equals(raw)) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(raw);
            if (value < min || value > max) {
                return fallback;
            }
            return value;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public static LocalTime parseTime(String scheduleTime) {
        if (scheduleTime == null || scheduleTime.isBlank()) {
            return LocalTime.of(9, 0);
        }
        try {
            return LocalTime.parse(scheduleTime.trim());
        } catch (DateTimeParseException ex) {
            return LocalTime.of(9, 0);
        }
    }

    public static ZoneId zoneOf(String timezone) {
        try {
            return ZoneId.of(timezone == null || timezone.isBlank() ? "Europe/Moscow" : timezone);
        } catch (DateTimeException ex) {
            return ZoneId.of("Europe/Moscow");
        }
    }

    public static LocalDate today(String timezone, Instant now) {
        return now.atZone(zoneOf(timezone)).toLocalDate();
    }

    private static String stringVal(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
