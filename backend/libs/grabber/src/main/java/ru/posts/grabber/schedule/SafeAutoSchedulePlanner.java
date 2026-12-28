package ru.posts.grabber.schedule;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;

/**
 * Safe auto-scheduling for one VK account: up to {@link #DAILY_BUDGET} grabber posts per calendar
 * day, one post about every {@link #STEP_SECONDS} seconds with a small random jitter, spread over
 * the target groups fairly ("everyone gets one before anyone gets two").
 *
 * <p>Pure logic: the caller loads group history and persists the result.
 */
public final class SafeAutoSchedulePlanner {

    public static final int DAILY_BUDGET = 400;
    public static final int STEP_SECONDS = 216;
    public static final int JITTER_SECONDS = 25;

    private SafeAutoSchedulePlanner() {}

    /**
     * One target group.
     *
     * @param lastAt latest published or scheduled grabber slot of the group, {@code null} if never
     * @param ready whether the group can take the post right now (active, content not yet there)
     */
    public record Group(UUID id, Instant lastAt, boolean ready) {}

    /** Grabber posts already placed for the account on one calendar day. */
    public record DayLoad(LocalDate day, int count) {}

    public record Decision(UUID groupId, Instant at, LocalDate day) {}

    /** Account-wide timing state, updated as slots are planned. */
    public static final class AccountState {
        private Instant lastSlotAt;
        private final Instant pausedUntil;
        private final Map<LocalDate, Integer> dayLoads;
        private final Map<UUID, Map<LocalDate, Integer>> groupDayLoads;

        public AccountState(
                Instant lastSlotAt,
                Instant pausedUntil,
                Map<LocalDate, Integer> dayLoads,
                Map<UUID, Map<LocalDate, Integer>> groupDayLoads) {
            this.lastSlotAt = lastSlotAt;
            this.pausedUntil = pausedUntil;
            this.dayLoads = dayLoads == null ? new HashMap<>() : new HashMap<>(dayLoads);
            this.groupDayLoads = new HashMap<>();
            if (groupDayLoads != null) {
                groupDayLoads.forEach((k, v) -> this.groupDayLoads.put(k, new HashMap<>(v)));
            }
        }

        public Instant lastSlotAt() {
            return lastSlotAt;
        }

        public Instant pausedUntil() {
            return pausedUntil;
        }

        public Map<LocalDate, Integer> dayLoads() {
            return dayLoads;
        }

        public Map<UUID, Map<LocalDate, Integer>> groupDayLoads() {
            return groupDayLoads;
        }
    }

    /** Next free account slot at or after {@code earliest}, inside a day that still has budget. */
    public static Instant nextSlot(
            AccountState state,
            Instant earliest,
            ZoneId zone,
            int budget,
            Random random,
            Function<Instant, Instant> window) {
        Random rng = random == null ? new Random() : random;
        Instant cursor = earliest;
        if (state.lastSlotAt() != null) {
            int jitter = rng.nextInt(2 * JITTER_SECONDS + 1) - JITTER_SECONDS;
            Instant afterLast = state.lastSlotAt().plusSeconds(STEP_SECONDS + jitter);
            if (afterLast.isAfter(cursor)) {
                cursor = afterLast;
            }
        }
        if (state.pausedUntil() != null && state.pausedUntil().isAfter(cursor)) {
            cursor = state.pausedUntil();
        }
        for (int guard = 0; guard < 10_000; guard++) {
            if (window != null) {
                Instant open = window.apply(cursor);
                if (open != null && open.isAfter(cursor)) {
                    cursor = open;
                }
            }
            LocalDate day = cursor.atZone(zone).toLocalDate();
            int used = state.dayLoads().getOrDefault(day, 0);
            if (used < budget) {
                return cursor;
            }
            cursor = day.plusDays(1).atStartOfDay(zone).toInstant();
        }
        throw new IllegalStateException("No free safe-schedule slot");
    }

    /**
     * Fair group choice for a slot on {@code day}: fewest posts on that day first, then the group
     * whose last post is oldest (never posted first). Groups without ready content are skipped.
     */
    public static UUID chooseGroup(List<Group> groups, AccountState state, LocalDate day) {
        Map<UUID, Map<LocalDate, Integer>> loads = state.groupDayLoads();
        Comparator<Group> order = Comparator.comparingInt(
                        (Group g) -> loads.getOrDefault(g.id(), Map.of()).getOrDefault(day, 0))
                .thenComparing(Group::lastAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(g -> g.id().toString());
        return groups.stream().filter(Group::ready).min(order).map(Group::id).orElse(null);
    }

    /** Plans one post. Returns {@code null} when no group has ready content. */
    public static Decision planOne(
            List<Group> groups,
            AccountState state,
            Instant now,
            ZoneId zone,
            int budget,
            Random random,
            Function<Instant, Instant> window) {
        if (groups.stream().noneMatch(Group::ready)) {
            return null;
        }
        Instant at = nextSlot(state, now, zone, budget, random, window);
        LocalDate day = at.atZone(zone).toLocalDate();
        UUID group = chooseGroup(groups, state, day);
        if (group == null) {
            return null;
        }
        return new Decision(group, at, day);
    }

    /** Records a placed slot in the mutable state. */
    public static void record(AccountState state, Decision decision, List<Group> groups) {
        state.dayLoads().merge(decision.day(), 1, Integer::sum);
        state.groupDayLoads()
                .computeIfAbsent(decision.groupId(), ignored -> new HashMap<>())
                .merge(decision.day(), 1, Integer::sum);
        if (state.lastSlotAt() == null || decision.at().isAfter(state.lastSlotAt())) {
            state.lastSlotAt = decision.at();
        }
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            if (g.id().equals(decision.groupId())) {
                groups.set(i, new Group(g.id(), decision.at(), g.ready()));
            }
        }
    }

    /**
     * Reorders items so posts from the same donor do not go back-to-back when avoidable. Always
     * takes the donor with the most remaining items that differs from the previous donor.
     */
    public static <T> List<T> interleaveByDonor(List<T> items, Function<T, String> donor, String previousDonor) {
        if (items == null || items.size() < 2) {
            return items == null ? List.of() : List.copyOf(items);
        }
        Map<String, List<T>> buckets = new LinkedHashMap<>();
        for (T item : items) {
            String key = donor.apply(item);
            buckets.computeIfAbsent(key == null ? "" : key, ignored -> new ArrayList<>())
                    .add(item);
        }
        List<T> out = new ArrayList<>(items.size());
        String last = previousDonor;
        while (out.size() < items.size()) {
            String best = null;
            for (Map.Entry<String, List<T>> e : buckets.entrySet()) {
                if (e.getValue().isEmpty() || Objects.equals(e.getKey(), last)) {
                    continue;
                }
                if (best == null || e.getValue().size() > buckets.get(best).size()) {
                    best = e.getKey();
                }
            }
            if (best == null) {
                // Only the previous donor is left.
                for (Map.Entry<String, List<T>> e : buckets.entrySet()) {
                    if (!e.getValue().isEmpty()) {
                        best = e.getKey();
                        break;
                    }
                }
            }
            out.add(buckets.get(best).remove(0));
            last = best;
        }
        return out;
    }

    /** Pause length for the silent fuse: 20 to 30 minutes. */
    public static Duration fusePause(Random random) {
        Random rng = random == null ? new Random() : random;
        return Duration.ofMinutes(20).plusSeconds(rng.nextInt(10 * 60 + 1));
    }
}
