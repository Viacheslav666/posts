package ru.posts.security.oauth;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds one VK ID refresh HTTP request for a chosen {@link VkRefreshStrategy}. Query values and
 * form fields are {@code application/x-www-form-urlencoded}. The prepared URI is already encoded;
 * callers must send it as a {@link URI} so the client does not encode it a second time.
 */
public final class VkIdRefreshRequest {

    public record Prepared(URI uri, String body, String sentScope, VkRefreshStrategy strategy, String redirectUri) {
        public Prepared {
            if (uri == null) {
                throw new IllegalArgumentException("uri is required");
            }
            if (body == null) {
                body = "";
            }
            if (strategy == null) {
                strategy = VkRefreshStrategy.DEFAULT;
            }
        }
    }

    private VkIdRefreshRequest() {}

    public static Prepared prepare(
            VkRefreshStrategy strategy,
            String tokenUri,
            String clientId,
            String deviceId,
            String state,
            String refreshToken,
            String scope,
            String redirectUri) {
        VkRefreshStrategy chosen = strategy == null ? VkRefreshStrategy.DEFAULT : strategy;
        if (tokenUri == null || tokenUri.isBlank()) {
            throw new IllegalArgumentException("VK token URI is required");
        }
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new IllegalArgumentException("refresh_token is required");
        }
        if (chosen.sdkCompatible()) {
            return sdkCompatible(tokenUri, clientId, deviceId, state, refreshToken, scope, redirectUri);
        }
        return formBody(chosen, tokenUri, clientId, deviceId, state, refreshToken, scope);
    }

    public static String resolveRedirectUri(String stored, String fallback) {
        if (stored != null && !stored.isBlank()) {
            return stored.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.trim();
        }
        return null;
    }

    private static Prepared sdkCompatible(
            String tokenUri,
            String clientId,
            String deviceId,
            String state,
            String refreshToken,
            String scope,
            String redirectUri) {
        if (redirectUri == null || redirectUri.isBlank()) {
            throw new IllegalStateException(
                    "SDK_COMPATIBLE refresh requires the original redirect_uri or POSTS_CHANNELS_VK_REDIRECT_URI");
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("grant_type", "refresh_token");
        query.put("client_id", nullToEmpty(clientId));
        query.put("device_id", nullToEmpty(deviceId));
        query.put("redirect_uri", redirectUri.trim());
        query.put("state", nullToEmpty(state));
        String sentScope = null;
        if (scope != null && !scope.isBlank()) {
            sentScope = scope;
            query.put("scope", scope);
        }
        String uri = appendQuery(tokenUri, form(query));
        String body = "refresh_token=" + enc(refreshToken);
        return new Prepared(URI.create(uri), body, sentScope, VkRefreshStrategy.SDK_COMPATIBLE, redirectUri.trim());
    }

    private static Prepared formBody(
            VkRefreshStrategy strategy,
            String tokenUri,
            String clientId,
            String deviceId,
            String state,
            String refreshToken,
            String scope) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("grant_type", "refresh_token");
        fields.put("refresh_token", refreshToken);
        fields.put("client_id", nullToEmpty(clientId));
        fields.put("device_id", nullToEmpty(deviceId));
        fields.put("state", nullToEmpty(state));
        String sentScope = null;
        if (strategy.sendsScope() && scope != null && !scope.isBlank()) {
            sentScope = scope;
            fields.put("scope", scope);
        }
        return new Prepared(URI.create(tokenUri), form(fields), sentScope, strategy, null);
    }

    static String appendQuery(String tokenUri, String query) {
        if (query == null || query.isBlank()) {
            return tokenUri;
        }
        return tokenUri.contains("?") ? tokenUri + "&" + query : tokenUri + "?" + query;
    }

    static String form(Map<String, String> fields) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(enc(entry.getKey())).append('=').append(enc(nullToEmpty(entry.getValue())));
        }
        return sb.toString();
    }

    static String enc(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
