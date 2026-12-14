package ru.posts.social.vk;

import org.slf4j.Logger;

/** Logs VK method failures without access tokens. */
public final class VkFailureLog {

    private VkFailureLog() {}

    public static void warn(Logger log, String method, Object errorCode, String errorMessage) {
        warn(log, method, errorCode, null, errorMessage, null);
    }

    /**
     * Logs the concrete method, VK code, subcode and parameter names. Values are not logged: they
     * can contain the access token.
     */
    public static void warn(
            Logger log, String method, Object errorCode, Object errorSubcode, String errorMessage, String paramKeys) {
        if (log == null) {
            return;
        }
        log.warn(
                "VK API failure method={} error_code={} error_subcode={} error_msg={} request_param_keys={}",
                method == null || method.isBlank() ? "vk" : method,
                errorCode,
                errorSubcode == null ? "" : errorSubcode,
                redact(errorMessage),
                paramKeys == null ? "" : paramKeys);
    }

    /** Strips VK ID / classic access tokens and {@code access_token} query values. */
    public static String redact(String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        String redacted = message.replaceAll("vk[12]\\.[A-Za-z0-9._\\-]+", "[redacted]");
        return redacted.replaceAll("(?i)access_token=[^&\\s\"']+", "access_token=[redacted]");
    }
}
