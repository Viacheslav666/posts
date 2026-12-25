package ru.posts.api.tools;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses VK wall post links such as {@code https://vk.com/wall-123_456}. */
public final class VkWallLinkParser {

    private static final Pattern WALL = Pattern.compile(
            "(?:https?://)?(?:m\\.)?(?:vk\\.com|vk\\.ru)/wall(-?\\d+)_(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern BARE = Pattern.compile("^wall(-?\\d+)_(\\d+)$", Pattern.CASE_INSENSITIVE);

    private VkWallLinkParser() {}

    public record WallPostRef(long ownerId, long postId) {
        public String key() {
            return ownerId + "_" + postId;
        }
    }

    public static List<WallPostRef> parseAll(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<WallPostRef> refs = new ArrayList<>();
        for (String line : raw.split("\\R")) {
            WallPostRef ref = parseOne(line);
            if (ref != null && seen.add(ref.key())) {
                refs.add(ref);
            }
        }
        return refs;
    }

    public static List<WallPostRef> parseAll(List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return List.of();
        }
        return parseAll(String.join("\n", lines));
    }

    public static WallPostRef parseOne(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        Matcher matcher = WALL.matcher(value);
        if (matcher.find()) {
            return new WallPostRef(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)));
        }
        Matcher bare = BARE.matcher(value.toLowerCase(Locale.ROOT));
        if (bare.matches()) {
            return new WallPostRef(Long.parseLong(bare.group(1)), Long.parseLong(bare.group(2)));
        }
        return null;
    }
}
