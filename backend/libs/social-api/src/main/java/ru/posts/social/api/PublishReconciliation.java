package ru.posts.social.api;

/**
 * Result of checking whether a publish call already landed.
 *
 * <p>{@link Status#CONFIRMED} is an identifier match (idempotency key or fingerprint marker).
 * Matching text and time is not confirmation. A failed read is {@link Status#INCONCLUSIVE}, not
 * proof that the post is absent.
 */
public record PublishReconciliation(Status status, PublishResult result) {

    public enum Status {
        CONFIRMED,
        NOT_FOUND,
        INCONCLUSIVE
    }

    public PublishReconciliation {
        if (status == null) {
            throw new IllegalArgumentException("status");
        }
        if (status == Status.CONFIRMED && result == null) {
            throw new IllegalArgumentException("confirmed reconciliation requires a result");
        }
    }

    public static PublishReconciliation confirmed(PublishResult result) {
        return new PublishReconciliation(Status.CONFIRMED, result);
    }

    public static PublishReconciliation notFound() {
        return new PublishReconciliation(Status.NOT_FOUND, null);
    }

    public static PublishReconciliation inconclusive() {
        return new PublishReconciliation(Status.INCONCLUSIVE, null);
    }
}
