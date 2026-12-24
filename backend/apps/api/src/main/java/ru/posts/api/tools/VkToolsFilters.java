package ru.posts.api.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

/** Shared filter helpers for wall / photo / video scans. */
public final class VkToolsFilters {

    private VkToolsFilters() {}

    public static Instant instant(Map<String, Object> filters, String key) {
        if (filters == null || filters.get(key) == null) {
            return null;
        }
        Object value = filters.get(key);
        if (value instanceof Instant instant) {
            return instant;
        }
        String raw = String.valueOf(value);
        if (raw.isBlank() || "null".equals(raw)) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    public static boolean bool(Map<String, Object> filters, String key) {
        if (filters == null || filters.get(key) == null) {
            return false;
        }
        Object value = filters.get(key);
        if (value instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    public static Integer integer(Map<String, Object> filters, String key) {
        if (filters == null || filters.get(key) == null) {
            return null;
        }
        Object value = filters.get(key);
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static String text(Map<String, Object> filters, String key) {
        if (filters == null || filters.get(key) == null) {
            return null;
        }
        String value = String.valueOf(filters.get(key)).trim();
        return value.isEmpty() || "null".equals(value) ? null : value;
    }

    public static boolean inRange(long unixSeconds, Instant from, Instant to) {
        Instant at = Instant.ofEpochSecond(unixSeconds);
        if (from != null && at.isBefore(from)) {
            return false;
        }
        if (to != null && at.isAfter(to)) {
            return false;
        }
        return true;
    }

    public static boolean matchesWall(JsonNode post, Map<String, Object> filters) {
        Instant from = instant(filters, "from");
        Instant to = instant(filters, "to");
        if (!inRange(post.path("date").asLong(0), from, to)) {
            return false;
        }
        if (bool(filters, "onlyReposts") && !post.has("copy_history")) {
            return false;
        }
        String text = post.path("text").asText("");
        if (bool(filters, "onlyWithLinks") && !containsLink(text) && !hasLinkAttachment(post)) {
            return false;
        }
        String keyword = text(filters, "keyword");
        if (keyword != null && !text.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT))) {
            return false;
        }
        return true;
    }

    public static boolean matchesDated(JsonNode item, Map<String, Object> filters) {
        Instant from = instant(filters, "from");
        Instant to = instant(filters, "to");
        long date = item.path("date")
                .asLong(item.path("created").asLong(item.path("adding_date").asLong(0)));
        if (!inRange(date, from, to)) {
            return false;
        }
        String keyword = text(filters, "keyword");
        if (keyword == null) {
            return true;
        }
        String haystack = (item.path("title").asText("") + " "
                        + item.path("description").asText("") + " "
                        + item.path("text").asText(""))
                .toLowerCase(Locale.ROOT);
        return haystack.contains(keyword.toLowerCase(Locale.ROOT));
    }

    public static boolean containsLink(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("http://") || lower.contains("https://") || lower.contains("vk.cc/");
    }

    private static boolean hasLinkAttachment(JsonNode post) {
        JsonNode attachments = post.path("attachments");
        if (!attachments.isArray()) {
            return false;
        }
        for (JsonNode attachment : attachments) {
            if ("link".equals(attachment.path("type").asText())) {
                return true;
            }
        }
        return false;
    }
}
