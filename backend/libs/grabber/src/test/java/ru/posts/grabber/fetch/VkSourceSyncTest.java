package ru.posts.grabber.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VkSourceSyncTest {

    @Test
    void firstConnectImportsNothingAndAnchorsAtNewest() {
        VkSourceSync.Result result = VkSourceSync.scan(
                VkSourceSync.Checkpoint.none(),
                false,
                new VkSourceSync.Settings(20, 5, 100, 5),
                (offset, count) -> seen(posts(1, 20), offset, count));

        assertThat(result.posts()).isEmpty();
        assertThat(result.anchorOnly()).isTrue();
        assertThat(result.lagging()).isFalse();
        assertThat(result.checkpoint().anchored()).isTrue();
        assertThat(result.checkpoint().headPostId()).isEqualTo(20L);
    }

    @Test
    void secondScanCapturesTwentyFivePostsPastOnePage() {
        VkSourceSync.Checkpoint anchored = new VkSourceSync.Checkpoint(20L, Instant.EPOCH, 20L, null, true);
        VkSourceSync.Result result = VkSourceSync.scan(
                anchored,
                false,
                new VkSourceSync.Settings(20, 5, 100, 5),
                (offset, count) -> seen(posts(1, 45), offset, count));

        assertThat(result.lagging()).isFalse();
        assertThat(result.posts()).hasSize(25);
        assertThat(result.posts()).extracting(VkSourceSync::postId).containsExactlyInAnyOrderElementsOf(ids(21, 45));
        assertThat(result.checkpoint().headPostId()).isEqualTo(45L);
        assertThat(result.checkpoint().syncedThroughPostId()).isEqualTo(45L);
        assertThat(result.checkpoint().coveredFromPostId()).isNull();
    }

    @Test
    void unfinishedCatchUpStaysLaggingAndKeepsTheGap() {
        VkSourceSync.Checkpoint anchored = new VkSourceSync.Checkpoint(20L, Instant.EPOCH, 20L, null, true);
        VkSourceSync.Result result = VkSourceSync.scan(
                anchored,
                false,
                new VkSourceSync.Settings(20, 1, 100, 5),
                (offset, count) -> seen(posts(1, 80), offset, count));

        assertThat(result.lagging()).isTrue();
        assertThat(result.posts()).hasSize(20);
        assertThat(result.checkpoint().headPostId()).isEqualTo(80L);
        assertThat(result.checkpoint().syncedThroughPostId()).isEqualTo(20L);
        assertThat(result.checkpoint().coveredFromPostId()).isNotNull();
        assertThat(result.checkpoint().coveredFromPostId()).isLessThanOrEqualTo(61L);
    }

    private static List<Long> ids(int from, int to) {
        List<Long> out = new ArrayList<>();
        for (int id = from; id <= to; id++) {
            out.add((long) id);
        }
        return out;
    }

    private static List<SourceCandidate> posts(int from, int to) {
        List<SourceCandidate> out = new ArrayList<>();
        for (int id = from; id <= to; id++) {
            out.add(SourceCandidate.of(
                    "vk",
                    "-123",
                    "wall-123_" + id,
                    "https://vk.com/wall-123_" + id,
                    "-123",
                    "text " + id,
                    null,
                    List.of(),
                    List.of(),
                    List.of(),
                    false,
                    false,
                    Map.of("is_pinned", false)));
        }
        return out;
    }

    private static List<VkSourceSync.SeenPost> seen(List<SourceCandidate> posts, int offset, int count) {
        List<SourceCandidate> newestFirst = posts.stream()
                .sorted(Comparator.comparingLong(VkSourceSync::postId).reversed())
                .toList();
        int from = Math.min(Math.max(offset, 0), newestFirst.size());
        int to = Math.min(from + count, newestFirst.size());
        List<VkSourceSync.SeenPost> page = new ArrayList<>();
        for (SourceCandidate candidate : newestFirst.subList(from, to)) {
            page.add(new VkSourceSync.SeenPost(
                    VkSourceSync.postId(candidate), candidate.publishedAt(), false, candidate));
        }
        return page;
    }
}
