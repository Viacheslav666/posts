package ru.posts.grabber.token;

import java.util.Optional;
import java.util.UUID;

/** Resolves an access token for reading VK source walls. */
public interface GrabberTokenProvider {

    Optional<String> resolveVkToken(UUID workspaceId, UUID targetChannelId);

    /**
     * User token of the connected channel. Upload and publishing must not fall back to the app
     * service key. The default is empty: only providers that actually hold a channel token return
     * one.
     */
    default Optional<String> resolveTargetUploadToken(UUID workspaceId, UUID targetChannelId) {
        return Optional.empty();
    }
}
