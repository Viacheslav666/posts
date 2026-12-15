package ru.posts.grabber.dispatch;

import java.time.Instant;
import java.util.UUID;

public interface GrabberAttemptGuard {

    /** False when {@code attempt} is no longer the attempt stored on the run. */
    boolean stillOwns(UUID runId, int attempt);

    /**
     * Moves the lease forward while this attempt still owns the run. False when a newer attempt has
     * taken over.
     */
    default boolean renewLease(UUID runId, int attempt, Instant leaseUntil) {
        return stillOwns(runId, attempt);
    }
}
