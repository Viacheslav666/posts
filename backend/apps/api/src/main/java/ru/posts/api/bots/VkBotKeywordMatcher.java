package ru.posts.api.bots;

import java.util.Locale;

/** Case-insensitive keyword matching for commentator and chatbot commands. */
public final class VkBotKeywordMatcher {

    private VkBotKeywordMatcher() {}

    public static boolean containsKeyword(String text, String keyword) {
        if (text == null || keyword == null) {
            return false;
        }
        String haystack = normalize(text);
        String needle = normalize(keyword);
        if (haystack.isEmpty() || needle.isEmpty()) {
            return false;
        }
        return haystack.contains(needle);
    }

    public static boolean equalsCommand(String text, String command) {
        if (text == null || command == null) {
            return false;
        }
        String left = normalize(text);
        String right = normalize(command);
        if (right.startsWith("/")) {
            right = right.substring(1);
        }
        if (left.startsWith("/")) {
            left = left.substring(1);
        }
        return !right.isEmpty() && (left.equals(right) || left.startsWith(right + " "));
    }

    public static String remainderAfterCommand(String text, String command) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        String cmd = command == null ? "" : command.trim();
        if (cmd.startsWith("/")) {
            cmd = cmd.substring(1);
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        String prefix = "/" + cmd.toLowerCase(Locale.ROOT);
        if (lower.startsWith(prefix)) {
            return trimmed.substring(Math.min(trimmed.length(), prefix.length()))
                    .trim();
        }
        if (lower.startsWith(cmd.toLowerCase(Locale.ROOT))) {
            return trimmed.substring(Math.min(trimmed.length(), cmd.length())).trim();
        }
        return trimmed;
    }

    static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
    }
}
