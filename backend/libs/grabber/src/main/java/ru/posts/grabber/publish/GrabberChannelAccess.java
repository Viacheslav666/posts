package ru.posts.grabber.publish;

import java.util.UUID;
import ru.posts.grabber.token.GrabberTokenProvider;
import ru.posts.persistence.entity.ChannelEntity;

/** Publishing and media upload use only the connected channel user token. */
public final class GrabberChannelAccess {

    public static final String RECONNECT_STATUS = "channel_reconnect";
    public static final String RECONNECT_REASON = "Переподключите канал";
    public static final String AWAITING_LIMIT_STATUS = "awaiting_limit";
    public static final String AWAITING_LIMIT_REASON = "ожидает лимита";

    private GrabberChannelAccess() {}

    public static boolean canPublish(GrabberTokenProvider tokens, ChannelEntity channel, UUID workspaceId) {
        if (channel == null) {
            return false;
        }
        if (!"vk".equalsIgnoreCase(channel.getNetwork())) {
            return true;
        }
        if ("reauth_required".equals(channel.getStatus())) {
            return false;
        }
        return tokens.resolveTargetUploadToken(workspaceId, channel.getId()).isPresent();
    }
}
