package ru.posts.social.vk;

import java.util.Locale;
import java.util.Set;
import ru.posts.social.api.ErrorClass;

/**
 * Classifies a VK {@code error_code} using the method name, the VK message and the scopes actually
 * granted to the token. Error 15 is never treated as "reconnect the channel".
 */
public final class VkErrorPolicy {

    private VkErrorPolicy() {}

    public record Decision(ErrorClass errorClass, String reasonCode, boolean reauthChannel) {}

    public static Decision decide(String method, int code, String message, Set<String> grantedScopes) {
        String normalized = method == null || method.isBlank() ? "vk" : method;
        return switch (code) {
            case 6, 9 -> new Decision(ErrorClass.RATE_LIMITED, "rate_limited", false);
            case 1, 10 -> new Decision(ErrorClass.RETRYABLE, "retryable", false);
            case 5, 1051 -> new Decision(ErrorClass.AUTH, "auth", true);
            case 203, 212 -> new Decision(ErrorClass.PERMANENT, "channel_access", false);
            case 14 -> new Decision(ErrorClass.PERMANENT, "captcha", false);
            case 15 -> decideAccessDenied(normalized, message, grantedScopes);
            default -> new Decision(ErrorClass.PERMANENT, "vk:" + code, false);
        };
    }

    private static Decision decideAccessDenied(String method, String message, Set<String> grantedScopes) {
        String scope = requiredScope(method);
        boolean mentionsScopes = mentionsCurrentScopes(message);
        boolean granted = scope != null && hasScope(grantedScopes, scope);
        if (scope != null && !granted && (mentionsScopes || isMediaMethod(method))) {
            return new Decision(ErrorClass.PERMANENT, "missing_scope:" + scope, false);
        }
        if (isMediaMethod(method) || "wall.post".equals(method) || method.startsWith("wall.")) {
            return new Decision(ErrorClass.PERMANENT, "vk_denied:" + method + ":15", false);
        }
        return new Decision(ErrorClass.PERMANENT, "vk_denied:" + method + ":15", false);
    }

    static boolean isMediaMethod(String method) {
        if (method == null) {
            return false;
        }
        return method.startsWith("photos.")
                || method.startsWith("video.")
                || method.startsWith("docs.")
                || method.startsWith("shortVideo.")
                || method.startsWith("stories.")
                || "photos.upload".equals(method)
                || "video.upload".equals(method)
                || "docs.upload".equals(method)
                || "clips.upload".equals(method)
                || "stories.upload".equals(method);
    }

    /** Scope the method needs. Null when the method is not tied to one of the publish scopes. */
    public static String requiredScope(String method) {
        if (method == null) {
            return null;
        }
        if (method.startsWith("photos.") || "photos.upload".equals(method)) {
            return "photos";
        }
        if (method.startsWith("video.")
                || method.startsWith("shortVideo.")
                || "video.upload".equals(method)
                || "clips.upload".equals(method)) {
            return "video";
        }
        if (method.startsWith("docs.") || "docs.upload".equals(method)) {
            return "docs";
        }
        if (method.startsWith("stories.") || "stories.upload".equals(method)) {
            return "stories";
        }
        if (method.startsWith("wall.")) {
            return "wall";
        }
        return null;
    }

    public static boolean hasScope(Set<String> grantedScopes, String scope) {
        if (grantedScopes == null || scope == null || scope.isBlank()) {
            return false;
        }
        for (String granted : grantedScopes) {
            if (granted != null && granted.equalsIgnoreCase(scope)) {
                return true;
            }
        }
        return false;
    }

    private static boolean mentionsCurrentScopes(String message) {
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("current scopes") || lower.contains("current scope");
    }
}
