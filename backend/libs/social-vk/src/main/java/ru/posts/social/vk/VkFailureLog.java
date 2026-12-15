package ru.posts.social.vk;

import org.slf4j.Logger;
import ru.posts.common.log.SecretRedactor;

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

    /** Strips VK ID / classic tokens, refresh tokens and key material. */
    public static String redact(String message) {
        return SecretRedactor.redact(message);
    }
}
