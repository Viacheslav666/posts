package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChannelConnectSelectionTest {

    @Test
    void reconnectDoesNotConsumeSlotsAndNewOnesFillTheRest() {
        ChannelConnectSelection.Outcome<String> outcome = ChannelConnectSelection.select(
                List.of("old-a", "old-b", "new-1", "new-2", "new-3"), id -> id, Set.of("old-a", "old-b"), 1, 3);

        assertThat(outcome.accepted()).containsExactly("old-a", "old-b", "new-1");
        assertThat(outcome.created()).isEqualTo(1);
        assertThat(outcome.refreshed()).isEqualTo(2);
        assertThat(outcome.skipped()).isEqualTo(2);
        assertThat(outcome.skippedTargets()).containsExactly("new-2", "new-3");
        assertThat(outcome.notice())
                .contains("1 из 3")
                .contains("Лимит тарифа 3")
                .doesNotContain("—");
    }

    @Test
    void zeroRemainingStillRefreshesExisting() {
        ChannelConnectSelection.Outcome<String> outcome =
                ChannelConnectSelection.select(List.of("old", "new"), id -> id, Set.of("old"), 0, 100);

        assertThat(outcome.accepted()).containsExactly("old");
        assertThat(outcome.created()).isZero();
        assertThat(outcome.skipped()).isEqualTo(1);
    }

    @Test
    void reconnecting997ExistingGroupsDoesNotUseRemainingSlots() {
        var ids = java.util.stream.IntStream.range(0, 997)
                .mapToObj(Integer::toString)
                .toList();
        var result = ChannelConnectSelection.select(ids, id -> id, Set.copyOf(ids), 3, 1000);
        assertThat(result.refreshed()).isEqualTo(997);
        assertThat(result.created()).isZero();
        assertThat(result.skippedTargets()).isEmpty();
    }

    @Test
    void largePlansCountOnlyUniqueNewConnections() {
        for (int cap : List.of(1250, 1500, 2000, 2500, 3000)) {
            for (int count : List.of(cap - 1, cap, cap + 1)) {
                var ids = java.util.stream.IntStream.range(0, count)
                        .mapToObj(Integer::toString)
                        .toList();
                var selection = ChannelConnectSelection.select(ids, id -> id, Set.of(), cap, cap);
                assertThat(selection.created()).isEqualTo(Math.min(count, cap));
                assertThat(selection.skippedTargets()).hasSize(Math.max(count - cap, 0));
            }
            var result = ChannelConnectSelection.select(
                    List.of("old", "new", "new", "extra"), id -> id, Set.of("old"), 1, cap);
            assertThat(result.accepted()).containsExactly("old", "new");
            assertThat(result.skipped()).isOne();
            assertThat(result.notice()).contains(String.valueOf(cap));
        }
    }
}
