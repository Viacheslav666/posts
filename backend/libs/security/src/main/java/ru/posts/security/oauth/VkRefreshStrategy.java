package ru.posts.security.oauth;

import java.util.Locale;

/**
 * How a VK ID {@code refresh_token} grant is posted. The process uses exactly one strategy per
 * request. Strategies are never tried in sequence on the same refresh token.
 *
 * <ul>
 *   <li>{@link #LEGACY}: every field, including {@code scope}, in the POST body. Default, so
 *       production keeps {@code wall} and {@code groups} on refresh until an operator opts in.
 *   <li>{@link #NO_SCOPE}: same POST body as {@link #LEGACY} without {@code scope}. Diagnostic only:
 *       VK ID then returns the default {@code vkid.personal_info} grant.
 *   <li>{@link #SDK_COMPATIBLE}: VK ID Web SDK layout (service fields in the query string, {@code
 *       refresh_token} in the body) plus explicit {@code scope} so refresh cannot drop publishing
 *       rights.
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

    /**
     * Production refresh must name {@code wall} and {@code groups}. Omitting {@code scope} makes VK
     * ID issue a {@code vkid.personal_info} token, and {@code wall.post} then fails with 1051.
     */
    public boolean sendsScope() {
        return this == LEGACY || this == SDK_COMPATIBLE;
    }

    public boolean sdkCompatible() {
        return this == SDK_COMPATIBLE;
    }
}
