package ru.posts.grabber.read;

import java.util.List;
import java.util.UUID;
import ru.posts.grabber.fetch.SourceCandidate;

/**
 * VK wall preview and screen-name resolution. Implemented in-process by ingest and, in the test
 * profile, by the API. Production API talks to ingest over Rabbit instead.
 */
public interface GrabberReadGateway {

    List<SourceCandidate> preview(UUID workspaceId, UUID channelId, List<String> sourceIds, int limit);

    List<String> resolve(UUID workspaceId, UUID channelId, List<String> sourceIds);
}
