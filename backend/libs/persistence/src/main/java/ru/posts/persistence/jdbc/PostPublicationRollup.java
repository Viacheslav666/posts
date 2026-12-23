package ru.posts.persistence.jdbc;

import java.util.List;

/** Decides the aggregate post status from publication states. */
public final class PostPublicationRollup {

    private PostPublicationRollup() {}

    /**
     * {@code failed} only when the post has at least one publication and every one of them is
     * {@code failed_permanent}.
     */
    public static boolean allFailedPermanent(List<String> states) {
        if (states == null || states.isEmpty()) {
            return false;
        }
        for (String state : states) {
            if (!"failed_permanent".equals(state)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Aggregate post status from publication states.
     *
     * @param scheduledInFuture true when {@code posts.scheduled_at} is still in the future
     * @return a post status, or null when there is nothing to roll up
     */
    public static String aggregate(List<String> states, boolean scheduledInFuture) {
        if (states == null || states.isEmpty()) {
            return null;
        }
        boolean anyInProgress = false;
        boolean anyWaiting = false;
        boolean anySucceeded = false;
        boolean anyFailed = false;
        boolean anyActive = false;
        for (String state : states) {
            if (state == null || "cancelled".equals(state)) {
                continue;
            }
            anyActive = true;
            switch (state) {
                case "in_progress" -> anyInProgress = true;
                case "succeeded" -> anySucceeded = true;
                case "failed_permanent" -> anyFailed = true;
                case "pending",
                        "queued",
                        "failed_retryable",
                        "waiting_for_channel",
                        "waiting_permissions" -> anyWaiting = true;
                default -> anyWaiting = true;
            }
        }
        if (!anyActive) {
            return null;
        }
        if (anyInProgress) {
            return "publishing";
        }
        if (anyWaiting) {
            if (scheduledInFuture && !anySucceeded && !anyFailed) {
                return "scheduled";
            }
            if (anySucceeded || anyFailed) {
                return "publishing";
            }
            return "queued";
        }
        if (anySucceeded && anyFailed) {
            return "partially_published";
        }
        if (anySucceeded) {
            return "published";
        }
        if (anyFailed) {
            return "failed";
        }
        return null;
    }
}
