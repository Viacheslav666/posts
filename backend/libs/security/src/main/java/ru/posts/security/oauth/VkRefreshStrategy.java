package ru.posts.security.oauth;

import java.util.Locale;

/**
 * How a VK ID {@code refresh_token} grant is posted. The process uses exactly one strategy per
 * request. Strategies are never tried in sequence on the same refresh token.
 *
 * <ul>
 *   <li>{@link #LEGACY} — current production format: every field, including {@code scope}, in the
 *       POST body. Default, so a rollout can stay on the previous request until an operator opts in.
 *   <li>{@link #NO_SCOPE} — same POST body as {@link #LEGACY} without {@code scope}.
 *   <li>{@link #SDK_COMPATIBLE} — official VK ID Web SDK {@code refreshToken}: service fields in the
 *       query string, {@code refresh_token} in the body, no {@code scope}.
 * </ul>
 */
public enum VkRefreshStrategy {
    LEGACY,
    NO_SCOPE,
    SDK_COMPATIBLE;

    public static final String ENV_NAME = "POSTS_VK_REFRESH_STRATEGY";
    public static final VkRefreshStrategy DEFAULT = LEGACY;

    public static VkRefreshStrategy parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        for (VkRefreshStrategy strategy : values()) {
            if (strategy.name().equals(normalized)) {
                return strategy;
            }
        }
        throw new IllegalArgumentException("Unknown " + ENV_NAME + " value. Use LEGACY, NO_SCOPE, or SDK_COMPATIBLE.");
    }

    public boolean sendsScope() {
        return this == LEGACY;
    }

    public boolean sdkCompatible() {
        return this == SDK_COMPATIBLE;
    }
}
