package ru.posts.grabber.dispatch;

import java.util.UUID;

public interface GrabberAttemptGuard {

    /** False when {@code attempt} is no longer the attempt stored on the run. */
    boolean stillOwns(UUID runId, int attempt);
}
