package ru.posts.contests;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses VK wall post URLs into owner_id and post_id. */
public record VkPostUrl(long ownerId, long postId) {

    private static final Pattern WALL = Pattern.compile("wall(-?\\d+)_(\\d+)", Pattern.CASE_INSENSITIVE);

    public String wallKey() {
        return "wall" + ownerId + "_" + postId;
    }

    public static VkPostUrl parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("VK post URL is required");
        }
        String value = raw.trim();
        Matcher direct = WALL.matcher(value);
        if (direct.find()) {
            return new VkPostUrl(Long.parseLong(direct.group(1)), Long.parseLong(direct.group(2)));
        }
        try {
            URI uri = URI.create(value.contains("://") ? value : "https://" + value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!host.endsWith("vk.com") && !host.endsWith("vk.ru") && !host.endsWith("vkontakte.ru")) {
                throw new IllegalArgumentException("URL must point to a VK post");
            }
            String haystack = (uri.getPath() == null ? "" : uri.getPath())
                    + "?"
                    + (uri.getQuery() == null ? "" : uri.getQuery())
                    + "#"
                    + (uri.getFragment() == null ? "" : uri.getFragment());
            Matcher matcher = WALL.matcher(haystack);
            if (matcher.find()) {
                return new VkPostUrl(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)));
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Cannot parse VK post URL", ex);
        }
        throw new IllegalArgumentException("Cannot parse VK post URL");
    }
}
