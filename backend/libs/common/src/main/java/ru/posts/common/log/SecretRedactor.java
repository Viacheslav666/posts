package ru.posts.common.log;

/**
 * Strips access tokens, refresh tokens and key material from text that may be logged, stored on a
 * publication, or shown in a notification. The redacted value is safe to print; the original is not.
 */
public final class SecretRedactor {

    private SecretRedactor() {}

    public static String redact(String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        String redacted = message.replaceAll(
                "(?i)\"(access_token|refresh_token|client_secret|kek|dek)\"\\s*:\\s*\"[^\"]*\"",
                "\"$1\":\"[redacted]\"");
        redacted = redacted.replaceAll(
                "(?i)(access_token|refresh_token|client_secret|kek|dek)=[^&\\s\"']+", "$1=[redacted]");
        return redacted.replaceAll("vk[12]\\.[A-Za-z0-9._\\-]+", "[redacted]");
    }
}
