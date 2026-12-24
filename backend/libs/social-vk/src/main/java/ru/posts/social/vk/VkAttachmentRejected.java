package ru.posts.social.vk;

import java.util.Locale;
import ru.posts.social.api.SocialApiException;

/** Detects wall.post failures caused by a reused attachment that this group cannot use. */
public final class VkAttachmentRejected {

    private VkAttachmentRejected() {}

    public static boolean matches(Throwable error) {
        if (!(error instanceof SocialApiException social)) {
            return false;
        }
        String method = social.method().orElse("");
        if (!method.isBlank() && !"wall.post".equals(method)) {
            return false;
        }
        String code = social.providerCode().orElse("");
        String message = social.getMessage() == null ? "" : social.getMessage().toLowerCase(Locale.ROOT);
        if ("100".equals(code)
                && (message.contains("attachment") || message.contains("photo") || message.contains("video"))) {
            return true;
        }
        return message.contains("invalid attachment")
                || message.contains("attachments are invalid")
                || message.contains("cannot attach")
                || (message.contains("access denied") && (message.contains("photo") || message.contains("attachment")));
    }
}
