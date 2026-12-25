package ru.posts.api.tools;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extracts a VK screen name, numeric id, or club/public/id token from user input. */
public final class VkScreenNameParser {

    private static final Pattern CLUB = Pattern.compile("^(club|public|event)(\\d+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern USER = Pattern.compile("^id(\\d+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern WALL = Pattern.compile("^wall(-?\\d+)_\\d+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIGITS = Pattern.compile("^-?\\d+$");

    private VkScreenNameParser() {}

    public record Parsed(String screenName, Long numericId, boolean groupHint) {}

    public static Parsed parse(String raw) {
        if (raw == null) {
            return new Parsed("", null, false);
        }
        String value = raw.trim();
        if (value.startsWith("@")) {
            value = value.substring(1).trim();
        }
        if (value.contains("://") || value.startsWith("vk.com/") || value.startsWith("m.vk.com/")) {
            value = pathFromUrl(value);
        }
        int slash = value.indexOf('/');
        if (slash >= 0) {
            value = value.substring(0, slash);
        }
        int q = value.indexOf('?');
        if (q >= 0) {
            value = value.substring(0, q);
        }
        value = value.trim();
        if (value.isEmpty()) {
            return new Parsed("", null, false);
        }
        Matcher wall = WALL.matcher(value);
        if (wall.matches()) {
            long id = Long.parseLong(wall.group(1));
            return new Parsed(value, id, id < 0);
        }
        Matcher club = CLUB.matcher(value);
        if (club.matches()) {
            long id = Long.parseLong(club.group(2));
            return new Parsed(value.toLowerCase(Locale.ROOT), -id, true);
        }
        Matcher user = USER.matcher(value);
        if (user.matches()) {
            long id = Long.parseLong(user.group(1));
            return new Parsed(value.toLowerCase(Locale.ROOT), id, false);
        }
        if (DIGITS.matcher(value).matches()) {
            long id = Long.parseLong(value);
            return new Parsed(value, id, id < 0);
        }
        return new Parsed(value, null, false);
    }

    private static String pathFromUrl(String value) {
        String candidate = value.contains("://") ? value : "https://" + value;
        try {
            URI uri = URI.create(candidate);
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (path.startsWith("/")) {
                path = path.substring(1);
            }
            return path;
        } catch (IllegalArgumentException ex) {
            return value;
        }
    }
}
