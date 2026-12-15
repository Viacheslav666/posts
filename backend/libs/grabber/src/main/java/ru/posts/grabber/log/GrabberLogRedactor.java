package ru.posts.grabber.log;

import java.util.regex.Pattern;

/** Strips access tokens, refresh tokens and KEK material from grabber log and error text. */
public final class GrabberLogRedactor {

    private static final Pattern ASSIGNED = Pattern.compile(
            "(?i)(access_token|refresh_token|client_secret|password|kek|api_key)(\\s*[:=]\\s*)(\"[^\"]*\"|[^\\s&,;\"}]+)");

    private static final Pattern JSON_FIELD = Pattern.compile(
            "(?i)\"(access_token|refresh_token|client_secret|password|kek|api_key)\"\\s*:\\s*\"[^\"]*\"");

    private GrabberLogRedactor() {}

    public static String redact(String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        String value = JSON_FIELD.matcher(message).replaceAll("\"$1\":\"[redacted]\"");
        value = ASSIGNED.matcher(value).replaceAll("$1$2[redacted]");
        return value;
    }
}
