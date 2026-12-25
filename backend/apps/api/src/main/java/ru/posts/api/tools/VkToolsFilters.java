package ru.posts.api.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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

    public static Double decimal(Map<String, Object> filters, String key) {
        if (filters == null || filters.get(key) == null) {
            return null;
        }
        Object value = filters.get(key);
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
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

    public static List<String> strings(Map<String, Object> filters, String key) {
        if (filters == null || filters.get(key) == null) {
            return List.of();
        }
        Object value = filters.get(key);
        List<String> items = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                addSplit(items, item == null ? null : String.valueOf(item));
            }
        } else {
            addSplit(items, String.valueOf(value));
        }
        return items;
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
        if (!matchesAuthor(post, text(filters, "authorFilter"))) {
            return false;
        }
        if (!matchesAttachments(post, strings(filters, "attachmentTypes"))) {
            return false;
        }
        if (!inIntRange(metric(post, "likes"), integer(filters, "likesFrom"), integer(filters, "likesTo"))) {
            return false;
        }
        if (!inIntRange(metric(post, "comments"), integer(filters, "commentsFrom"), integer(filters, "commentsTo"))) {
            return false;
        }
        if (!inIntRange(metric(post, "views"), integer(filters, "viewsFrom"), integer(filters, "viewsTo"))) {
            return false;
        }
        if (!inIntRange(metric(post, "reposts"), integer(filters, "repostsFrom"), integer(filters, "repostsTo"))) {
            return false;
        }
        int views = metric(post, "views");
        if (!inDoubleRange(
                ratio(metric(post, "likes"), views),
                decimal(filters, "likesViewsFrom"),
                decimal(filters, "likesViewsTo"))) {
            return false;
        }
        if (!inDoubleRange(
                ratio(metric(post, "comments"), views),
                decimal(filters, "commentsViewsFrom"),
                decimal(filters, "commentsViewsTo"))) {
            return false;
        }
        if (!inDoubleRange(
                ratio(metric(post, "reposts"), views),
                decimal(filters, "repostsViewsFrom"),
                decimal(filters, "repostsViewsTo"))) {
            return false;
        }
        String haystack = wallText(post, bool(filters, "checkRepostText"));
        if (bool(filters, "onlyWithLinks") && !containsLink(haystack) && !hasLinkAttachment(post)) {
            return false;
        }
        String keyword = text(filters, "keyword");
        if (keyword != null && !haystack.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (!matchesAllowWords(haystack, strings(filters, "allowWords"))) {
            return false;
        }
        if (matchesDenyWords(haystack, strings(filters, "denyWords"))) {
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

    public static String wallApiFilter(String authorFilter) {
        if (authorFilter == null || authorFilter.isBlank() || "all".equals(authorFilter)) {
            return "all";
        }
        if ("owner".equals(authorFilter) || "community".equals(authorFilter)) {
            return "owner";
        }
        if ("users".equals(authorFilter) || "others".equals(authorFilter)) {
            return "others";
        }
        return "all";
    }

    static boolean matchesAuthor(JsonNode post, String authorFilter) {
        if (authorFilter == null || authorFilter.isBlank() || "all".equals(authorFilter)) {
            return true;
        }
        long ownerId = post.path("owner_id").asLong(0);
        long fromId = post.path("from_id").asLong(ownerId);
        boolean fromOwner = fromId == ownerId;
        if ("owner".equals(authorFilter) || "community".equals(authorFilter)) {
            return fromOwner;
        }
        if ("users".equals(authorFilter) || "others".equals(authorFilter)) {
            return !fromOwner;
        }
        return true;
    }

    static boolean matchesAttachments(JsonNode post, List<String> selected) {
        if (selected == null || selected.isEmpty()) {
            return true;
        }
        Set<String> types = attachmentKinds(post);
        for (String wanted : selected) {
            if ("none".equals(wanted) && types.isEmpty()) {
                return true;
            }
            if (types.contains(wanted)) {
                return true;
            }
        }
        return false;
    }

    static Set<String> attachmentKinds(JsonNode post) {
        Set<String> kinds = new LinkedHashSet<>();
        collectAttachmentKinds(post.path("attachments"), kinds);
        JsonNode history = post.path("copy_history");
        if (history.isArray()) {
            for (JsonNode item : history) {
                collectAttachmentKinds(item.path("attachments"), kinds);
            }
        }
        return kinds;
    }

    static String wallText(JsonNode post, boolean includeReposts) {
        StringBuilder builder = new StringBuilder(post.path("text").asText(""));
        if (includeReposts) {
            JsonNode history = post.path("copy_history");
            if (history.isArray()) {
                for (JsonNode item : history) {
                    builder.append('\n').append(item.path("text").asText(""));
                }
            }
        }
        return builder.toString();
    }

    static int metric(JsonNode post, String field) {
        JsonNode node = post.path(field);
        if (node.isNumber()) {
            return node.asInt();
        }
        if (node.path("count").isNumber()) {
            return node.path("count").asInt();
        }
        return 0;
    }

    static double ratio(int part, int views) {
        if (views <= 0) {
            return 0d;
        }
        return (part * 100d) / views;
    }

    static boolean inIntRange(int value, Integer from, Integer to) {
        if (from != null && value < from) {
            return false;
        }
        if (to != null && value > to) {
            return false;
        }
        return true;
    }

    static boolean inDoubleRange(double value, Double from, Double to) {
        if (from != null && value < from) {
            return false;
        }
        if (to != null && value > to) {
            return false;
        }
        return true;
    }

    private static boolean matchesAllowWords(String haystack, List<String> words) {
        if (words == null || words.isEmpty()) {
            return true;
        }
        String lower = haystack.toLowerCase(Locale.ROOT);
        for (String word : words) {
            if (lower.contains(word.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesDenyWords(String haystack, List<String> words) {
        if (words == null || words.isEmpty()) {
            return false;
        }
        String lower = haystack.toLowerCase(Locale.ROOT);
        for (String word : words) {
            if (lower.contains(word.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasLinkAttachment(JsonNode post) {
        return attachmentKinds(post).contains("link");
    }

    private static void collectAttachmentKinds(JsonNode attachments, Set<String> kinds) {
        if (!attachments.isArray()) {
            return;
        }
        for (JsonNode attachment : attachments) {
            String type = attachment.path("type").asText("");
            switch (type) {
                case "photo" -> kinds.add("photo");
                case "album" -> kinds.add("album");
                case "audio" -> kinds.add("audio");
                case "audio_playlist" -> kinds.add("playlist");
                case "video" -> {
                    kinds.add("video");
                    String videoType = attachment.path("video").path("type").asText("");
                    if ("short_video".equals(videoType) || "clip".equals(videoType)) {
                        kinds.add("video");
                    }
                }
                case "clip" -> kinds.add("video");
                case "poll" -> kinds.add("poll");
                case "doc" -> kinds.add("doc");
                case "article" -> kinds.add("article");
                case "page" -> kinds.add("wiki");
                case "link" -> kinds.add("link");
                default -> {
                    // Unknown attachment types are ignored unless the post has none of the selected kinds.
                }
            }
        }
    }

    private static void addSplit(List<String> items, String raw) {
        if (raw == null) {
            return;
        }
        for (String part : raw.split("\\R")) {
            String value = part.trim();
            if (!value.isEmpty() && !"null".equals(value)) {
                items.add(value);
            }
        }
    }
}
