package ru.posts.messaging.ingest;

import java.util.List;
import java.util.UUID;

/** Request from the API to the ingest worker for a VK read that must not run inside the API. */
public record GrabberReadCommand(
        String operation, UUID workspaceId, UUID channelId, List<String> sourceIds, Integer limit) {}
