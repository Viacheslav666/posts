package ru.posts.messaging.ingest;

import java.util.List;

/** Reply to {@link GrabberReadCommand}. Messages are already redacted. */
public record GrabberReadReply(
        boolean ok,
        String errorCode,
        String errorMessage,
        List<String> resolvedIds,
        List<Item> items) {

    public record Item(
            String sourceNetwork,
            String sourceId,
            String remotePostId,
            String sourcePermalink,
            String sourceName,
            String contentText) {}
}
