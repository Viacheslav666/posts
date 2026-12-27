package ru.posts.grabber.schedule;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import ru.posts.grabber.config.GrabberConfigSupport;

/**
 * Spreads one grabbed post across target groups. The first group keeps the base time; each later
 * group is delayed by a random number of minutes. A slot that lands outside the working window
 * moves to the next opening, and the following gap is counted from that opening.
 */
public final class GroupStaggerSchedule {

    public static final int DEFAULT_MIN_MINUTES = 3;
    public static final int DEFAULT_MAX_MINUTES = 5;
    public static final int MAX_MINUTES = 120;

    private GroupStaggerSchedule() {}

    public static boolean enabled(Map<String, Object> config) {
        return maxMinutes(config) > 0;
    }

    public static int minMinutes(Map<String, Object> config) {
        return clamp(intVal(schedule(config).get("group_stagger_min_minutes"), DEFAULT_MIN_MINUTES));
    }

    public static int maxMinutes(Map<String, Object> config) {
        return clamp(intVal(schedule(config).get("group_stagger_max_minutes"), DEFAULT_MAX_MINUTES));
    }

    /**
     * One instant per group, in the order the caller will publish. A single group, or a disabled
     * stagger ({@code max = 0}), keeps {@code base} for every group.
     */
    public static List<Instant> times(Map<String, Object> config, Instant base, int groupCount, Random random) {
        Instant start = base == null ? Instant.now() : base;
        int count = Math.max(0, groupCount);
        if (count == 0) {
            return List.of();
        }
        if (count == 1 || !enabled(config)) {
            return java.util.Collections.nCopies(count, start);
        }
        int min = minMinutes(config);
        int max = maxMinutes(config);
        if (min > max) {
            int swap = min;
            min = max;
            max = swap;
        }
        Random rng = random == null ? new Random() : random;
        List<Instant> slots = new ArrayList<>(count);
        Instant cursor = start;
        slots.add(cursor);
        for (int i = 1; i < count; i++) {
            int gap = min + (max == min ? 0 : rng.nextInt(max - min + 1));
            Instant next = cursor.plus(gap, ChronoUnit.MINUTES);
            if (!WorkingWindow.isOpen(config, next)) {
                next = WorkingWindow.nextOpen(config, next);
            }
            slots.add(next);
            cursor = next;
        }
        return List.copyOf(slots);
    }

    private static Map<String, Object> schedule(Map<String, Object> config) {
        return GrabberConfigSupport.schedule(config);
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(value, MAX_MINUTES));
    }

    private static int intVal(Object value, int fallback) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(value.toString().trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
