package ru.posts.persistence.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PostPublicationRollupTest {

    @Test
    void allFailedPermanentOnlyWhenEveryPublicationEndedThatWay() {
        assertThat(PostPublicationRollup.allFailedPermanent(List.of())).isFalse();
        assertThat(PostPublicationRollup.allFailedPermanent(null)).isFalse();
        assertThat(PostPublicationRollup.allFailedPermanent(List.of("failed_permanent")))
                .isTrue();
        assertThat(PostPublicationRollup.allFailedPermanent(List.of("failed_permanent", "failed_permanent")))
                .isTrue();
        assertThat(PostPublicationRollup.allFailedPermanent(List.of("failed_permanent", "succeeded")))
                .isFalse();
        assertThat(PostPublicationRollup.allFailedPermanent(List.of("failed_permanent", "pending")))
                .isFalse();
        assertThat(PostPublicationRollup.allFailedPermanent(List.of("failed_permanent", "cancelled")))
                .isFalse();
        assertThat(PostPublicationRollup.allFailedPermanent(List.of("failed_retryable")))
                .isFalse();
    }

    @Test
    void aggregateCoversQueuePublishingPartialAndPublished() {
        assertThat(PostPublicationRollup.aggregate(List.of("pending"), true)).isEqualTo("scheduled");
        assertThat(PostPublicationRollup.aggregate(List.of("queued"), false)).isEqualTo("queued");
        assertThat(PostPublicationRollup.aggregate(List.of("in_progress"), false))
                .isEqualTo("publishing");
        assertThat(PostPublicationRollup.aggregate(List.of("succeeded", "failed_permanent"), false))
                .isEqualTo("partially_published");
        assertThat(PostPublicationRollup.aggregate(List.of("succeeded"), false)).isEqualTo("published");
        assertThat(PostPublicationRollup.aggregate(List.of("failed_permanent"), false))
                .isEqualTo("failed");
        assertThat(PostPublicationRollup.aggregate(List.of("succeeded", "pending"), false))
                .isEqualTo("publishing");
    }
}
