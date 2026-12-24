package ru.posts.social.vk;

import java.util.Locale;
import java.util.Set;
import ru.posts.common.log.SecretRedactor;
import ru.posts.social.api.ErrorClass;

/**
 * Classifies a VK {@code error_code} from the method, subcode, sanitized message, stored scopes and
 * the token version that made the call.
 *
 * <p>Error 15 never means "reconnect the channel". A scope saved earlier does not override a fresh
 * denial: {@code wall.post} 15/1133 is a token or application rights failure even when {@code wall}
 * is stored. Other 15s stay separate: community rights, a missing attachment right, or an unknown
 * cause. Expired and revoked tokens are not 15.
 */
public final class VkErrorPolicy {

    /** VK: the method cannot be called with the token's current scopes. */
    public static final String WALL_SCOPE_SUBCODE = "1133";

    private VkErrorPolicy() {}

    public record Decision(ErrorClass errorClass, String reasonCode, boolean reauthChannel, Integer tokenVersion) {

        public Decision(ErrorClass errorClass, String reasonCode, boolean reauthChannel) {
            this(errorClass, reasonCode, reauthChannel, null);
        }
    }

    public static Decision decide(String method, int code, String message, Set<String> grantedScopes) {
        return decide(method, code, null, message, grantedScopes, null);
    }

    public static Decision decide(
            String method, int code, String subcode, String message, Set<String> grantedScopes, Integer tokenVersion) {
        String normalized = method == null || method.isBlank() ? "vk" : method;
        String sanitized = SecretRedactor.redact(message);
        return switch (code) {
            case 6, 9, 29 -> decision(ErrorClass.RATE_LIMITED, "rate_limited", false, tokenVersion);
            case 1, 10 -> decision(ErrorClass.RETRYABLE, "retryable", false, tokenVersion);
            case 5 -> decideTokenAuth(sanitized, tokenVersion);
            case 1051 -> decision(ErrorClass.AUTH, "auth", true, tokenVersion);
            case 203, 212 -> decision(ErrorClass.PERMANENT, "channel_access", false, tokenVersion);
            case 14 -> decision(ErrorClass.PERMANENT, "captcha", false, tokenVersion);
            case 15 -> decideAccessDenied(normalized, subcode, sanitized, grantedScopes, tokenVersion);
            default -> decision(ErrorClass.PERMANENT, "vk:" + code, false, tokenVersion);
        };
    }

    /** Code 5 only. Expired and revoked tokens ask for a reconnect; a bare authorization failure stays {@code auth}. */
    private static Decision decideTokenAuth(String message, Integer tokenVersion) {
        String lower = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (lower.contains("expire")) {
            return decision(ErrorClass.AUTH, "token_expired", true, tokenVersion);
        }
        if (lower.contains("revok")) {
            return decision(ErrorClass.AUTH, "token_revoked", true, tokenVersion);
        }
        return decision(ErrorClass.AUTH, "auth", true, tokenVersion);
    }

    private static Decision decideAccessDenied(
            String method, String subcode, String message, Set<String> grantedScopes, Integer tokenVersion) {
        boolean scopeDenied = isScopeSubcode(subcode);
        if ("wall.post".equals(method) && scopeDenied) {
            return decision(ErrorClass.PERMISSION, "token_scope_denied:wall", false, tokenVersion);
        }
        String scope = requiredScope(method);
        boolean granted = scope != null && hasScope(grantedScopes, scope);
        if (scope != null && isMediaMethod(method) && (scopeDenied || !granted)) {
            return decision(ErrorClass.PERMISSION, "missing_scope:" + scope, false, tokenVersion);
        }
        if (scope != null && !granted && mentionsCurrentScopes(message)) {
            return decision(ErrorClass.PERMISSION, "missing_scope:" + scope, false, tokenVersion);
        }
        if (!scopeDenied && isCommunityDenial(message)) {
            return decision(ErrorClass.PERMANENT, "community_access", false, tokenVersion);
        }
        return decision(ErrorClass.PERMANENT, "vk_unknown:" + method + ":15", false, tokenVersion);
    }

    private static Decision decision(
            ErrorClass errorClass, String reasonCode, boolean reauthChannel, Integer tokenVersion) {
        return new Decision(errorClass, reasonCode, reauthChannel, tokenVersion);
    }

    static boolean isScopeSubcode(String subcode) {
        return subcode != null && WALL_SCOPE_SUBCODE.equals(subcode.trim());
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

    /** Community or admin restriction, not a token-scope denial. */
    static boolean isCommunityDenial(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("community")
                || lower.contains("group")
                || lower.contains("сообществ")
                || lower.contains("администратор");
    }
}
