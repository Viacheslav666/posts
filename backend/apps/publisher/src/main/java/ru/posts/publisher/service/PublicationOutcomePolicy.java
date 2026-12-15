package ru.posts.publisher.service;

import ru.posts.social.api.PublishReconciliation;

/**
 * Decides whether an uncertain VK publish may be sent again.
 *
 * <p>A confirmed match is success. A completed read with no match may publish. An inconclusive
 * read (or a text-and-time coincidence) is not sent again unless the call has a confirmed
 * idempotency key or the user asked for a manual retry.
 */
public final class PublicationOutcomePolicy {

    public enum Next {
        SUCCESS,
        PUBLISH,
        HOLD
    }

    private PublicationOutcomePolicy() {}

    public static Next afterReconcile(
            PublishReconciliation reconciliation, boolean confirmedIdempotency, boolean manualRetry) {
        if (reconciliation != null
                && reconciliation.status() == PublishReconciliation.Status.CONFIRMED
                && reconciliation.result() != null) {
            return Next.SUCCESS;
        }
        if (reconciliation != null && reconciliation.status() == PublishReconciliation.Status.NOT_FOUND) {
            return Next.PUBLISH;
        }
        if (confirmedIdempotency || manualRetry) {
            return Next.PUBLISH;
        }
        return Next.HOLD;
    }

    /** Confirmed permission denials are not retried by the scheduler. */
    public static boolean autoRetry(ru.posts.social.api.ErrorClass errorClass) {
        if (errorClass == null) {
            return true;
        }
        return switch (errorClass) {
            case PERMANENT, PERMISSION, AUTH -> false;
            case RETRYABLE, RATE_LIMITED, UNKNOWN_OUTCOME -> true;
        };
    }
}
