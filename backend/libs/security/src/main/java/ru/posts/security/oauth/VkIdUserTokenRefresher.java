package ru.posts.security.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import ru.posts.common.log.SecretRedactor;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

/**
 * Rotates VK ID user tokens ({@code grant_type=refresh_token}) and persists the new pair. A pessimistic row lock plus
 * an expiry re-check stops two workers from presenting the same refresh token.
 */
public class VkIdUserTokenRefresher {

    private static final Logger log = LoggerFactory.getLogger(VkIdUserTokenRefresher.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PERSONAL_INFO_SCOPE = "vkid.personal_info";

    /**
     * Access token plus the scopes stored after this call. {@code rotated} is true only when the token version
     * changed, which means a refresh happened here or another worker already stored one.
     */
    public record RefreshedAccess(String accessToken, boolean rotated, Set<String> scopes, int tokenVersion) {
        public RefreshedAccess {
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        }
    }

    private final VkChannelConnectProperties properties;
    private final SocialAccountRepository accounts;
    private final WorkspaceDataKeyRepository keys;
    private final TokenCryptoService crypto;
    private final RestClient http;

    public VkIdUserTokenRefresher(
            VkChannelConnectProperties properties,
            SocialAccountRepository accounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            RestClient http) {
        this.properties = properties;
        this.accounts = accounts;
        this.keys = keys;
        this.crypto = crypto;
        this.http = http;
    }

    @Transactional
    public SocialAccountEntity ensureFresh(UUID accountId) {
        if (accountId == null) {
            return null;
        }
        SocialAccountEntity account = accounts.findByIdForUpdate(accountId).orElse(null);
        if (account == null || !shouldRefresh(account)) {
            return account;
        }
        String refresh = unseal(account.getWorkspaceId(), account.getRefreshTokenEnc());
        if (refresh == null || refresh.isBlank()) {
            return account;
        }
        String state = randomState();
        String requestedScope = scopeForRefresh(account, properties.vkScopes());
        RefreshAttempt attempt = postRefresh(refresh, account.getDeviceId(), state, requestedScope, account.getId());
        if (attempt.failure != null) {
            logFailure(attempt.failure);
            throw attempt.failure.error;
        }
        JsonNode body = attempt.body;
        String echoed = text(body, "state");
        if (echoed == null || !echoed.equals(state)) {
            throw new IllegalStateException("OAuth state mismatch for vk");
        }
        String access = text(body, "access_token");
        if (access == null || access.isBlank()) {
            throw new IllegalStateException("OAuth token exchange failed for vk");
        }
        String[] returnedScopes = parseScopes(body);
        account.setAccessTokenEnc(seal(account.getWorkspaceId(), access));
        String rotated = text(body, "refresh_token");
        if (rotated != null && !rotated.isBlank()) {
            account.setRefreshTokenEnc(seal(account.getWorkspaceId(), rotated));
        }
        long expiresIn = body.path("expires_in").asLong(3600);
        account.setTokenExpiresAt(Instant.now().plusSeconds(expiresIn));
        account.setTokenVersion(account.getTokenVersion() + 1);
        if (returnedScopes == null) {
            account.setScopesConfirmed(false);
        } else {
            account.setScopes(returnedScopes);
            account.setScopesConfirmed(true);
        }
        log.info(
                "VK ID refresh: socialAccountId={} requestedScope={} returnedScope={} scopesConfirmed={}",
                account.getId(),
                scopeLabel(attempt.sentScope),
                returnedScopes == null ? "absent" : String.join(" ", returnedScopes),
                account.isScopesConfirmed());
        account.setUpdatedAt(Instant.now());
        return accounts.save(account);
    }

    /**
     * Plaintext access token after a refresh when this account is a VK ID user token. Empty when the account is not
     * managed here (emulator or non-expiring tokens) so callers keep their existing unseal path.
     */
    @Transactional
    public Optional<String> refreshedAccessToken(UUID accountId) {
        return refreshedAccess(accountId).map(RefreshedAccess::accessToken);
    }

    /**
     * Same lookup as {@link #refreshedAccessToken(UUID)}. {@link RefreshedAccess#rotated()} is true only when the
     * token version changed during this call, so callers can skip rewriting scopes when no refresh ran.
     */
    @Transactional
    public Optional<RefreshedAccess> refreshedAccess(UUID accountId) {
        if (accountId == null || !properties.vkIdMode()) {
            return Optional.empty();
        }
        SocialAccountEntity account = accounts.findById(accountId).orElse(null);
        if (account == null || !isVkIdUserToken(account)) {
            return Optional.empty();
        }
        int versionBefore = account.getTokenVersion();
        SocialAccountEntity fresh = ensureFresh(accountId);
        if (fresh == null) {
            return Optional.empty();
        }
        String token = unseal(fresh.getWorkspaceId(), fresh.getAccessTokenEnc());
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        boolean rotated = fresh.getTokenVersion() != versionBefore;
        return Optional.of(new RefreshedAccess(token, rotated, copyScopes(fresh.getScopes()), fresh.getTokenVersion()));
    }

    private boolean shouldRefresh(SocialAccountEntity account) {
        if (!isVkIdUserToken(account)) {
            return false;
        }
        Instant expiresAt = account.getTokenExpiresAt();
        if (expiresAt == null) {
            return false;
        }
        return !expiresAt.isAfter(Instant.now().plus(5, ChronoUnit.MINUTES));
    }

    private boolean isVkIdUserToken(SocialAccountEntity account) {
        return properties.vkIdMode()
                && "vk".equals(account.getNetwork())
                && account.getDeviceId() != null
                && !account.getDeviceId().isBlank()
                && account.getRefreshTokenEnc() != null
                && account.getRefreshTokenEnc().length > 0;
    }

    /**
     * Scope sent on {@code grant_type=refresh_token}. Null means the parameter is omitted.
     *
     * <p>Confirmed scopes that include {@code wall} are sent as stored. Otherwise a non-empty
     * {@code requested_scopes} is united with the current scopes (requested first, no duplicates).
     * The configured channel scopes are the fallback. A list that is only {@code vkid.personal_info}
     * is replaced by those configured scopes when they are broader. An empty result is omitted.
     */
    static String scopeForRefresh(SocialAccountEntity account, String configuredScopes) {
        String[] scopes = account == null ? null : account.getScopes();
        String[] requested = account == null ? null : account.getRequestedScopes();
        boolean confirmed = account != null && account.isScopesConfirmed();
        List<String> chosen;
        if (confirmed && containsScope(scopes, "wall")) {
            chosen = distinctScopes(scopes);
        } else if (hasAnyScope(requested)) {
            chosen = unionScopes(requested, scopes);
        } else {
            chosen = distinctScopes(splitScopes(configuredScopes));
        }
        if (onlyPersonalInfo(chosen) && broaderThanPersonalInfo(configuredScopes)) {
            chosen = distinctScopes(splitScopes(configuredScopes));
        }
        if (chosen.isEmpty()) {
            return null;
        }
        return String.join(" ", chosen);
    }

    /**
     * Posts the refresh. A VK ID refresh token may be single-use, so a second call is made only when VK rejects
     * this request with {@code error=invalid_scope} and no access token was returned.
     */
    private RefreshAttempt postRefresh(
            String refreshToken, String deviceId, String state, String scope, UUID accountId) {
        RefreshAttempt first = executeRefresh(refreshToken, deviceId, state, scope);
        if (first.invalidScope && scope != null && !scope.isBlank()) {
            log.warn("VK ID refresh invalid_scope, retrying without scope: socialAccountId={}", accountId);
            return executeRefresh(refreshToken, deviceId, state, null);
        }
        return first;
    }

    private RefreshAttempt executeRefresh(String refreshToken, String deviceId, String state, String scope) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("grant_type", "refresh_token");
        fields.put("refresh_token", refreshToken);
        fields.put("client_id", properties.vkClientId());
        fields.put("device_id", deviceId);
        fields.put("state", state);
        if (scope != null && !scope.isBlank()) {
            fields.put("scope", scope);
        }
        try {
            JsonNode body = http.post()
                    .uri(properties.vkTokenUri())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form(fields))
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null || body.hasNonNull("error") || body.has("error_code")) {
                Failure failure = new Failure(
                        new IllegalStateException("OAuth token exchange failed for vk"),
                        null,
                        false,
                        body == null ? "empty" : safeErrorCode(body));
                return isInvalidScope(body) ? RefreshAttempt.invalid(failure) : RefreshAttempt.failed(failure);
            }
            return RefreshAttempt.ok(body, scope);
        } catch (RestClientResponseException ex) {
            String raw = ex.getResponseBodyAsString();
            boolean structured = structuredOauthError(raw);
            Failure failure = new Failure(
                    new IllegalStateException(
                            structured
                                    ? "OAuth token exchange rejected for vk"
                                    : "OAuth token exchange failed for vk without a provider error"),
                    ex.getStatusCode().value(),
                    structured,
                    null);
            return isInvalidScope(raw) ? RefreshAttempt.invalid(failure) : RefreshAttempt.failed(failure);
        }
    }

    private void logFailure(Failure failure) {
        if (failure.httpStatus != null) {
            log.warn(
                    "VK ID refresh HTTP {} {}",
                    failure.httpStatus,
                    failure.structured ? "rejected" : "without a provider error");
            return;
        }
        log.warn("VK ID refresh failed: error={}", failure.errorCode == null ? "unknown" : failure.errorCode);
    }

    /**
     * {@code null} when the response omitted {@code scope} (not confirmed, not a revocation). An empty
     * array means the provider explicitly returned no scopes.
     */
    static String[] parseScopes(JsonNode body) {
        if (body == null || !body.has("scope") || body.get("scope").isNull()) {
            return null;
        }
        JsonNode scope = body.get("scope");
        if (scope.isArray()) {
            java.util.List<String> values = new java.util.ArrayList<>();
            scope.forEach(item -> {
                String text = item.asText("").trim();
                if (!text.isEmpty()) {
                    values.add(text);
                }
            });
            return values.toArray(String[]::new);
        }
        String raw = scope.asText("").trim();
        if (raw.isEmpty()) {
            return new String[0];
        }
        return java.util.Arrays.stream(raw.split("[,\\s]+"))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .toArray(String[]::new);
    }

    private static boolean isInvalidScope(JsonNode body) {
        return body != null
                && body.hasNonNull("error")
                && body.get("error").isTextual()
                && "invalid_scope".equals(body.get("error").asText());
    }

    private static boolean isInvalidScope(String raw) {
        if (raw == null || raw.isBlank() || !raw.trim().startsWith("{")) {
            return false;
        }
        try {
            return isInvalidScope(JSON.readTree(raw));
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String scopeLabel(String sentScope) {
        return sentScope == null || sentScope.isBlank() ? "absent" : sentScope;
    }

    private static Set<String> copyScopes(String[] raw) {
        return Set.copyOf(distinctScopes(raw));
    }

    private static boolean containsScope(String[] values, String scope) {
        if (values == null || scope == null) {
            return false;
        }
        for (String value : values) {
            if (value != null && value.trim().equalsIgnoreCase(scope)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyScope(String[] values) {
        return !distinctScopes(values).isEmpty();
    }

    private static List<String> distinctScopes(String[] values) {
        List<String> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (values == null) {
            return result;
        }
        for (String value : values) {
            if (value == null) {
                continue;
            }
            String trimmed = value.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (seen.add(trimmed.toLowerCase(Locale.ROOT))) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private static List<String> unionScopes(String[] first, String[] second) {
        List<String> result = new ArrayList<>(distinctScopes(first));
        Set<String> seen = new LinkedHashSet<>();
        for (String scope : result) {
            seen.add(scope.toLowerCase(Locale.ROOT));
        }
        for (String scope : distinctScopes(second)) {
            if (seen.add(scope.toLowerCase(Locale.ROOT))) {
                result.add(scope);
            }
        }
        return result;
    }

    private static boolean onlyPersonalInfo(List<String> scopes) {
        if (scopes.isEmpty()) {
            return false;
        }
        for (String scope : scopes) {
            if (!PERSONAL_INFO_SCOPE.equalsIgnoreCase(scope)) {
                return false;
            }
        }
        return true;
    }

    private static boolean broaderThanPersonalInfo(String configuredScopes) {
        for (String scope : distinctScopes(splitScopes(configuredScopes))) {
            if (!PERSONAL_INFO_SCOPE.equalsIgnoreCase(scope)) {
                return true;
            }
        }
        return false;
    }

    private static String[] splitScopes(String raw) {
        if (raw == null || raw.isBlank()) {
            return new String[0];
        }
        return raw.trim().split("[,\\s]+");
    }

    private static boolean structuredOauthError(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String trimmed = raw.trim();
        return trimmed.startsWith("{") && (trimmed.contains("\"error\"") || trimmed.contains("\"error_code\""));
    }

    private static String safeErrorCode(JsonNode body) {
        String code = text(body, "error");
        if (code == null && body.has("error") && body.get("error").isObject()) {
            code = text(body.get("error"), "error_code");
        }
        return SecretRedactor.redact(code == null ? "unknown" : code);
    }

    private byte[] seal(UUID workspaceId, String plaintext) {
        return crypto.seal(dek(workspaceId), plaintext);
    }

    private String unseal(UUID workspaceId, byte[] blob) {
        if (blob == null || blob.length == 0 || (blob.length == 1 && blob[0] == 0)) {
            return null;
        }
        return crypto.unseal(dek(workspaceId), blob);
    }

    private byte[] dek(UUID workspaceId) {
        WorkspaceDataKeyEntity key =
                keys.findById(workspaceId).orElseThrow(() -> new IllegalStateException("Missing workspace DEK"));
        return crypto.unwrapDek(key.getDekEnc());
    }

    private static String form(Map<String, String> fields) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : fields.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue() == null ? "" : e.getValue()));
        }
        return sb.toString();
    }

    private static String randomState() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String value = node.get(field).asText();
        return value.isBlank() ? null : value;
    }

    private record RefreshAttempt(JsonNode body, String sentScope, Failure failure, boolean invalidScope) {
        static RefreshAttempt ok(JsonNode body, String sentScope) {
            return new RefreshAttempt(body, sentScope, null, false);
        }

        static RefreshAttempt invalid(Failure failure) {
            return new RefreshAttempt(null, null, failure, true);
        }

        static RefreshAttempt failed(Failure failure) {
            return new RefreshAttempt(null, null, failure, false);
        }
    }

    private record Failure(IllegalStateException error, Integer httpStatus, boolean structured, String errorCode) {}
}
