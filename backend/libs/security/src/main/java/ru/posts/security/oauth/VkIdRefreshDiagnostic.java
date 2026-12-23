package ru.posts.security.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Test-account diagnostic for VK ID scopes and one chosen refresh strategy. It never publishes a
 * post, never uploads media, and never writes tokens, {@code device_id}, or {@code state} into the
 * report.
 */
public final class VkIdRefreshDiagnostic {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Config(
            boolean testAccount,
            boolean allowLive,
            String tokenUri,
            String apiBaseUrl,
            String clientId,
            String redirectUri,
            String deviceId,
            String accessToken,
            String refreshToken,
            VkRefreshStrategy strategy,
            boolean refresh) {}

    public record Report(
            String strategy,
            String scopesBefore,
            String scopesAfter,
            String refreshReturnedScope,
            boolean wallBefore,
            boolean wallAfter,
            boolean scopesReduced,
            String notes) {
        public String render() {
            return """
                    VK ID refresh diagnostic (anonymized)
                    strategy=%s
                    scopesBefore=%s
                    scopesAfter=%s
                    refreshReturnedScope=%s
                    wallBefore=%s
                    wallAfter=%s
                    scopesReduced=%s
                    notes=%s
                    """
                    .formatted(
                            strategy,
                            scopesBefore,
                            scopesAfter,
                            refreshReturnedScope,
                            wallBefore,
                            wallAfter,
                            scopesReduced,
                            notes);
        }
    }

    private final HttpClient http;

    public VkIdRefreshDiagnostic() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    public VkIdRefreshDiagnostic(HttpClient http) {
        this.http = http;
    }

    public Report run(Config config) {
        validate(config);
        Probe before = probe(config, config.accessToken());
        if (!config.refresh()) {
            return report(config, before, before, "absent", "inspect only; refresh was not requested");
        }
        String state = randomState();
        VkIdRefreshRequest.Prepared prepared = VkIdRefreshRequest.prepare(
                config.strategy(),
                config.tokenUri(),
                config.clientId(),
                config.deviceId(),
                state,
                config.refreshToken(),
                config.strategy().sendsScope() ? VkChannelScopes.PUBLISHING_MEDIA : null,
                config.redirectUri());
        JsonNode body = postForm(prepared.uri(), prepared.body());
        if (body == null || body.hasNonNull("error") || body.has("error_code")) {
            String error = body == null ? "empty" : text(body, "error");
            return report(
                    config, before, before, "absent", "refresh failed error=" + (error == null ? "unknown" : error));
        }
        String echoed = text(body, "state");
        if (echoed != null && !echoed.equals(state)) {
            return report(config, before, before, "absent", "refresh failed error=state_mismatch");
        }
        String[] returned = VkIdUserTokenRefresher.parseScopes(body);
        String newAccess = text(body, "access_token");
        Probe after = newAccess == null ? before : probe(config, newAccess);
        if (returned != null) {
            after = after.withScopes(join(returned));
        }
        String refreshScope = returned == null ? "absent" : join(returned);
        boolean reduced = reduced(before.scopes(), after.scopes());
        String notes = reduced
                ? "granted scopes shrank after refresh; keep the anonymized report for VK support"
                : "granted scopes did not shrink on this imitation or test account";
        return report(config, before, after, refreshScope, notes);
    }

    public static void validate(Config config) {
        if (config == null || !config.testAccount()) {
            throw new IllegalStateException("Set POSTS_VK_DIAG_TEST_ACCOUNT=true for a dedicated test VK ID account");
        }
        if (blank(config.tokenUri()) || blank(config.clientId()) || blank(config.deviceId())) {
            throw new IllegalStateException("token URI, client_id, and device_id are required");
        }
        if (blank(config.accessToken()) && blank(config.refreshToken())) {
            throw new IllegalStateException("a test access_token or refresh_token is required");
        }
        if (config.refresh() && blank(config.refreshToken())) {
            throw new IllegalStateException("refresh requires POSTS_VK_DIAG_REFRESH_TOKEN");
        }
        if (liveHost(config.tokenUri()) && !config.allowLive()) {
            throw new IllegalStateException(
                    "Live VK ID requires POSTS_VK_DIAG_ALLOW_LIVE=true and a test account, never production tokens");
        }
        if (config.strategy() != null
                && config.strategy().sdkCompatible()
                && config.refresh()
                && blank(config.redirectUri())) {
            throw new IllegalStateException("SDK_COMPATIBLE diagnostic requires redirect_uri");
        }
    }

    static boolean liveHost(String tokenUri) {
        if (tokenUri == null) {
            return false;
        }
        String lower = tokenUri.toLowerCase(Locale.ROOT);
        return lower.contains("id.vk.ru") || lower.contains("id.vk.com");
    }

    static String scopesFromMask(int mask) {
        List<String> scopes = new ArrayList<>();
        addBit(scopes, mask, 4, "photos");
        addBit(scopes, mask, 16, "video");
        addBit(scopes, mask, 8192, "wall");
        addBit(scopes, mask, 131072, "docs");
        addBit(scopes, mask, 262144, "groups");
        return scopes.isEmpty() ? "none" : String.join(" ", scopes);
    }

    private Probe probe(Config config, String accessToken) {
        if (blank(accessToken) || blank(config.apiBaseUrl())) {
            return new Probe("unknown", false);
        }
        try {
            String form = "access_token=" + URLEncoder.encode(accessToken, StandardCharsets.UTF_8) + "&v=5.199";
            URI uri = URI.create(trimSlash(config.apiBaseUrl()) + "/method/account.getAppPermissions");
            JsonNode body = postForm(uri, form);
            if (body != null && body.has("response") && body.get("response").canConvertToInt()) {
                String scopes = scopesFromMask(body.get("response").asInt());
                return new Probe(scopes, VkChannelScopes.contains(VkChannelScopes.parse(scopes), "wall"));
            }
        } catch (RuntimeException ignored) {
            return new Probe("unavailable", false);
        }
        return new Probe("unavailable", false);
    }

    private JsonNode postForm(URI uri, String body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            String raw = response.body();
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return JSON.readTree(raw);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("VK ID diagnostic request interrupted");
        } catch (Exception ex) {
            throw new IllegalStateException("VK ID diagnostic request failed");
        }
    }

    private static Report report(Config config, Probe before, Probe after, String refreshScope, String notes) {
        VkRefreshStrategy strategy = config.strategy() == null ? VkRefreshStrategy.DEFAULT : config.strategy();
        return new Report(
                strategy.name(),
                before.scopes(),
                after.scopes(),
                refreshScope,
                before.wall(),
                after.wall(),
                reduced(before.scopes(), after.scopes()),
                notes);
    }

    static boolean reduced(String before, String after) {
        Set<String> left = setOf(before);
        Set<String> right = setOf(after);
        if (left.isEmpty() || right.isEmpty() || left.contains("unknown") || right.contains("unknown")) {
            return false;
        }
        if (left.contains("unavailable") || right.contains("unavailable") || left.contains("none")) {
            return false;
        }
        for (String scope : left) {
            if (!right.contains(scope)) {
                return true;
            }
        }
        return false;
    }

    public static String redact(String report, Config config) {
        String redacted = report == null ? "" : report;
        redacted = replaceSecret(redacted, config == null ? null : config.accessToken());
        redacted = replaceSecret(redacted, config == null ? null : config.refreshToken());
        redacted = replaceSecret(redacted, config == null ? null : config.deviceId());
        return redacted;
    }

    private static String replaceSecret(String text, String secret) {
        if (secret == null || secret.isBlank() || text == null) {
            return text;
        }
        return text.replace(secret, "[redacted]");
    }

    private static Set<String> setOf(String raw) {
        Set<String> values = new LinkedHashSet<>();
        for (String scope : VkChannelScopes.parse(raw)) {
            values.add(scope.toLowerCase(Locale.ROOT));
        }
        return values;
    }

    private static void addBit(List<String> scopes, int mask, int bit, String name) {
        if ((mask & bit) == bit) {
            scopes.add(name);
        }
    }

    private static String join(String[] scopes) {
        return scopes == null || scopes.length == 0 ? "none" : String.join(" ", scopes);
    }

    private static String randomState() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String value = node.get(field).asText();
        return value == null || value.isBlank() ? null : value;
    }

    private record Probe(String scopes, boolean wall) {
        Probe withScopes(String scopes) {
            String value = scopes == null || scopes.isBlank() ? this.scopes : scopes;
            return new Probe(value, VkChannelScopes.contains(VkChannelScopes.parse(value), "wall"));
        }
    }
}
