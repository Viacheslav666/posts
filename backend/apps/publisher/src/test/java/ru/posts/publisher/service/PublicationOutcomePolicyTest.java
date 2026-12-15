package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.PublishReconciliation;
import ru.posts.social.api.PublishResult;

class PublicationOutcomePolicyTest {

    @Test
    void confirmedMatchIsSuccessAndIsNotSentAgain() {
        PublishReconciliation confirmed =
                PublishReconciliation.confirmed(new PublishResult("42", "https://vk.com/wall-1_42"));

        assertThat(PublicationOutcomePolicy.afterReconcile(confirmed, false, false))
                .isEqualTo(PublicationOutcomePolicy.Next.SUCCESS);
    }

    @Test
    void notFoundMayPublish() {
        assertThat(PublicationOutcomePolicy.afterReconcile(PublishReconciliation.notFound(), false, false))
                .isEqualTo(PublicationOutcomePolicy.Next.PUBLISH);
    }

    @Test
    void inconclusiveWithoutIdempotencyIsHeld() {
        assertThat(PublicationOutcomePolicy.afterReconcile(PublishReconciliation.inconclusive(), false, false))
                .isEqualTo(PublicationOutcomePolicy.Next.HOLD);
    }

    @Test
    void inconclusiveWithConfirmedIdempotencyMayPublish() {
        assertThat(PublicationOutcomePolicy.afterReconcile(PublishReconciliation.inconclusive(), true, false))
                .isEqualTo(PublicationOutcomePolicy.Next.PUBLISH);
    }

    @Test
    void manualRetryOfInconclusivePublishesTheSameAttempt() {
        assertThat(PublicationOutcomePolicy.afterReconcile(PublishReconciliation.inconclusive(), false, true))
                .isEqualTo(PublicationOutcomePolicy.Next.PUBLISH);
    }

    @Test
    void confirmedPermissionDenialIsNotAutoRetried() {
        assertThat(PublicationOutcomePolicy.autoRetry(ErrorClass.PERMISSION)).isFalse();
        assertThat(PublicationOutcomePolicy.autoRetry(ErrorClass.PERMANENT)).isFalse();
        assertThat(PublicationOutcomePolicy.autoRetry(ErrorClass.RETRYABLE)).isTrue();
    }
}
