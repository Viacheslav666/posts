package ru.posts.security.oauth;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Channel-connect scopes for VK publishing. Parses space- or comma-separated lists, keeps a stable
 * order, and drops rights that publishing does not need ({@code friends}, {@code phone}, {@code
 * status}, {@code market}, and {@code offline} in VK ID mode).
 */
public final class VkChannelScopes {

    public static final String PUBLISHING_MEDIA = "groups wall photos video docs";

    private static final Set<String> NEVER_REQUEST = Set.of("friends", "phone", "status", "market");

    private VkChannelScopes() {}

    public static String[] parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return new String[0];
        }
        List<String> values = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String part : raw.trim().split("[,\\s]+")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (seen.add(trimmed.toLowerCase(Locale.ROOT))) {
                values.add(trimmed);
            }
        }
        return values.toArray(String[]::new);
    }

    public static String join(String[] scopes) {
        if (scopes == null || scopes.length == 0) {
            return "";
        }
        return String.join(" ", scopes);
    }

    /**
     * Scopes sent on the channel authorize URL and stored as {@code requested_scopes}. Blank input
     * uses the default: {@code groups wall photos video docs} in VK ID mode, plus {@code offline}
     * in legacy OAuth mode.
     */
    public static String resolve(String configured, boolean vkIdMode) {
        String[] parsed = parse(configured);
        if (parsed.length == 0) {
            return defaultScopes(vkIdMode);
        }
        List<String> kept = new ArrayList<>();
        for (String scope : parsed) {
            if (drop(scope, vkIdMode)) {
                continue;
            }
            kept.add(scope);
        }
        if (kept.isEmpty()) {
            return defaultScopes(vkIdMode);
        }
        return String.join(" ", kept);
    }

    private static String defaultScopes(boolean vkIdMode) {
        return vkIdMode ? PUBLISHING_MEDIA : PUBLISHING_MEDIA + " offline";
    }

    public static boolean drop(String scope, boolean vkIdMode) {
        if (scope == null || scope.isBlank()) {
            return true;
        }
        String key = scope.trim().toLowerCase(Locale.ROOT);
        if (NEVER_REQUEST.contains(key)) {
            return true;
        }
        return vkIdMode && "offline".equals(key);
    }

    public static boolean contains(String[] scopes, String wanted) {
        if (scopes == null || wanted == null) {
            return false;
        }
        for (String scope : scopes) {
            if (scope != null && scope.trim().equalsIgnoreCase(wanted)) {
                return true;
            }
        }
        return false;
    }
}
