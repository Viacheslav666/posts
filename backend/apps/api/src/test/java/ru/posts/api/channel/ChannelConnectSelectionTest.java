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
    void largePlansCountOnlyUniqueNewConnections() {
        for (int cap : List.of(1250, 1500, 2000, 2500, 3000)) {
            var result = ChannelConnectSelection.select(
                    List.of("old", "new", "new", "extra"), id -> id, Set.of("old"), 1, cap);
            assertThat(result.accepted()).containsExactly("old", "new");
            assertThat(result.skipped()).isOne();
            assertThat(result.notice()).contains(String.valueOf(cap));
        }
    }
}
