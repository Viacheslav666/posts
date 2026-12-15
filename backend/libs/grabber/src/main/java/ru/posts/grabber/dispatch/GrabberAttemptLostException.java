package ru.posts.grabber.dispatch;

import java.util.UUID;

/** A newer worker attempt already owns the run. The late writer must not commit. */
public class GrabberAttemptLostException extends RuntimeException {

    public GrabberAttemptLostException(UUID runId, int attempt) {
        super("grabber attempt " + attempt + " lost run " + runId);
    }
}
