package ru.posts.persistence.jdbc;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Spreads overdue publications so a reconnect or unpause does not fire them in one burst. Each
 * consecutive slot is 10 to 20 minutes after the previous one.
 */
public final class OverduePublicationSchedule {

    public static final int MIN_GAP_MINUTES = 10;
    public static final int MAX_GAP_MINUTES = 20;

    private OverduePublicationSchedule() {}

    public static List<Instant> slots(int count, Instant now, Random random) {
        if (count <= 0) {
            return List.of();
        }
        Random rng = random == null ? new Random() : random;
        Instant origin = now == null ? Instant.now() : now;
        List<Instant> times = new ArrayList<>(count);
        Instant cursor = origin;
        for (int i = 0; i < count; i++) {
            int gap = MIN_GAP_MINUTES + rng.nextInt(MAX_GAP_MINUTES - MIN_GAP_MINUTES + 1);
            cursor = cursor.plus(gap, ChronoUnit.MINUTES);
            times.add(cursor);
        }
        return List.copyOf(times);
    }
}
