package ru.posts.contests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class WinnerPickerTest {

    @Test
    void picksDeterministicWinnersAndLogsSeed() {
        List<Long> participants = List.of(5L, 1L, 9L, 1L, 3L);
        String seed = WinnerPicker.seedMaterial("wall-1_2", participants, 2, "like,member", "n1");
        WinnerPicker.Result first = WinnerPicker.pick(participants, 2, seed);
        WinnerPicker.Result second = WinnerPicker.pick(participants, 2, seed);
        assertThat(first.winners()).isEqualTo(second.winners());
        assertThat(first.winners()).hasSize(2);
        assertThat(first.eligible()).containsExactly(1L, 3L, 5L, 9L);
        assertThat(first.seed()).hasSize(64);
        assertThat(first.eligibleCount()).isEqualTo(4);
    }

    @Test
    void parsesWallUrls() {
        assertThat(VkPostUrl.parse("https://vk.com/wall-123_456").ownerId()).isEqualTo(-123L);
        assertThat(VkPostUrl.parse("https://vk.com/club123?w=wall-123_456").postId())
                .isEqualTo(456L);
        assertThatThrownBy(() -> VkPostUrl.parse("https://example.com/post"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
