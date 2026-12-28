package ru.posts.grabber.schedule;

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
import ru.posts.grabber.schedule.SafeAutoSchedulePlanner.AccountState;
import ru.posts.grabber.schedule.SafeAutoSchedulePlanner.Decision;
import ru.posts.grabber.schedule.SafeAutoSchedulePlanner.Group;

class SafeAutoSchedulePlannerTest {

    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");
    private static final Instant START =
            LocalDate.of(2026, 12, 28).atStartOfDay(MSK).toInstant();

    private static List<Group> groups(int n, Instant lastBase) {
        List<Group> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Instant last = lastBase == null ? null : lastBase.plusSeconds(i);
            list.add(new Group(new UUID(0, i + 1), last, true));
        }
        return list;
    }

    private record Placed(UUID group, Instant at, LocalDate day, String donor) {}

    private static List<Placed> simulate(List<Group> groups, int posts, AccountState state, Instant now) {
        List<Placed> out = new ArrayList<>();
        Random random = new Random(42);
        for (int i = 0; i < posts; i++) {
            Decision d = SafeAutoSchedulePlanner.planOne(
                    groups, state, now, MSK, SafeAutoSchedulePlanner.DAILY_BUDGET, random, null);
            if (d == null) {
                break;
            }
            SafeAutoSchedulePlanner.record(state, d, groups);
            out.add(new Placed(d.groupId(), d.at(), d.day(), null));
        }
        return out;
    }

    private static AccountState emptyState() {
        return new AccountState(null, null, null, null);
    }

    @Test
    void hundredGroupsCycleUpTo400PerDayWithSpacedPostsPerGroup() {
        List<Group> groups = groups(100, null);
        List<Placed> placed = simulate(groups, 400, emptyState(), START);
        assertThat(placed).hasSize(400);
        LocalDate day = START.atZone(MSK).toLocalDate();
        assertThat(placed).allMatch(p -> p.day().equals(day));

        Map<UUID, List<Instant>> byGroup = new HashMap<>();
        for (Placed p : placed) {
            byGroup.computeIfAbsent(p.group(), k -> new ArrayList<>()).add(p.at());
        }
        assertThat(byGroup).hasSize(100);
        for (List<Instant> times : byGroup.values()) {
            assertThat(times).hasSize(4);
            for (int i = 1; i < times.size(); i++) {
                // One full round of 100 groups at ~216 s is about 6 hours.
                assertThat(Duration.between(times.get(i - 1), times.get(i))).isGreaterThan(Duration.ofHours(5));
            }
        }
        // First round gives every group one post before any group gets a second.
        Set<UUID> firstRound = new HashSet<>();
        placed.subList(0, 100).forEach(p -> firstRound.add(p.group()));
        assertThat(firstRound).hasSize(100);

        for (int i = 1; i < placed.size(); i++) {
            long gap =
                    Duration.between(placed.get(i - 1).at(), placed.get(i).at()).getSeconds();
            assertThat(gap).isBetween(216L - 25, 216L + 25);
        }
    }

    @Test
    void thousandGroupsGetOnePostEachAcrossDaysFairly() {
        Instant old = START.minus(Duration.ofDays(30));
        List<Group> groups = groups(1000, old);
        AccountState state = emptyState();
        List<Placed> day1 = simulate(groups, 400, state, START);
        assertThat(day1).hasSize(400);
        Set<UUID> served1 = new HashSet<>();
        day1.forEach(p -> served1.add(p.group()));
        assertThat(served1).hasSize(400);
        // Oldest first: groups 0..399 have the oldest last post.
        for (int i = 0; i < 400; i++) {
            assertThat(served1).contains(new UUID(0, i + 1));
        }

        Instant nextDay = START.plus(Duration.ofDays(1));
        List<Placed> day2 = simulate(groups, 400, state, nextDay);
        Set<UUID> served2 = new HashSet<>();
        day2.forEach(p -> served2.add(p.group()));
        assertThat(served2).hasSize(400);
        assertThat(served2).doesNotContainAnyElementsOf(served1);

        List<Placed> day3 = simulate(groups, 400, state, START.plus(Duration.ofDays(2)));
        Set<UUID> served3 = new HashSet<>();
        day3.forEach(p -> served3.add(p.group()));
        Set<UUID> all = new HashSet<>(served1);
        all.addAll(served2);
        all.addAll(served3);
        assertThat(all).hasSize(1000);
    }

    @Test
    void dailyBudgetNeverExceeds400() {
        List<Group> groups = groups(10, null);
        AccountState state = emptyState();
        List<Placed> placed = simulate(groups, 450, state, START);
        Map<LocalDate, Integer> perDay = new HashMap<>();
        placed.forEach(p -> perDay.merge(p.day(), 1, Integer::sum));
        assertThat(perDay.values()).allMatch(c -> c <= 400);
        assertThat(perDay.get(START.atZone(MSK).toLocalDate())).isEqualTo(400);
    }

    @Test
    void skipsGroupsWithoutReadyContent() {
        List<Group> groups = new ArrayList<>(groups(3, null));
        groups.set(0, new Group(groups.get(0).id(), null, false));
        AccountState state = emptyState();
        List<Placed> placed = simulate(groups, 4, state, START);
        assertThat(placed)
                .extracting(Placed::group)
                .doesNotContain(groups.get(0).id());
        assertThat(placed).hasSize(4);

        List<Group> none = List.of(new Group(UUID.randomUUID(), null, false));
        assertThat(SafeAutoSchedulePlanner.planOne(none, emptyState(), START, MSK, 400, new Random(1), null))
                .isNull();
    }

    @Test
    void interleavesDonors() {
        List<String> items = List.of("a1", "a2", "a3", "b1", "c1");
        List<String> ordered = SafeAutoSchedulePlanner.interleaveByDonor(items, s -> s.substring(0, 1), null);
        assertThat(ordered).containsExactlyInAnyOrderElementsOf(items);
        int backToBack = 0;
        for (int i = 1; i < ordered.size(); i++) {
            if (ordered.get(i).charAt(0) == ordered.get(i - 1).charAt(0)) {
                backToBack++;
            }
        }
        assertThat(backToBack).isEqualTo(0);

        List<String> afterA =
                SafeAutoSchedulePlanner.interleaveByDonor(List.of("a9", "b2"), s -> s.substring(0, 1), "a");
        assertThat(afterA.getFirst()).isEqualTo("b2");
    }

    @Test
    void pausedAccountWaitsUntilPauseEnds() {
        Instant pauseEnd = START.plus(Duration.ofMinutes(25));
        AccountState state = new AccountState(null, pauseEnd, null, null);
        Decision d = SafeAutoSchedulePlanner.planOne(groups(5, null), state, START, MSK, 400, new Random(3), null);
        assertThat(d.at()).isAfterOrEqualTo(pauseEnd);
    }

    @Test
    void fusePauseIsBetween20And30Minutes() {
        Random r = new Random(7);
        for (int i = 0; i < 200; i++) {
            Duration d = SafeAutoSchedulePlanner.fusePause(r);
            assertThat(d).isBetween(Duration.ofMinutes(20), Duration.ofMinutes(30));
        }
    }
}
