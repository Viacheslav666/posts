package ru.posts.security.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import ru.posts.common.log.SecretRedactor;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.jdbc.OutboxJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

/**
 * Rotates VK ID user tokens ({@code grant_type=refresh_token}) and persists the new pair. A pessimistic row lock plus
 * an expiry re-check stops two workers from presenting the same refresh token. The write uses {@code REQUIRES_NEW} so a
 * later publication failure cannot roll the new pair back.
 */
public class VkIdUserTokenRefresher {

    private static final Logger log = LoggerFactory.getLogger(VkIdUserTokenRefresher.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PERSONAL_INFO_SCOPE = "vkid.personal_info";
    public static final String REASON_REFRESH_SCOPE_NARROWED = "refresh_scope_narrowed";
    public static final String REASON_REFRESH_SCOPE_NARROWED_RETRYING = "refresh_scope_narrowed_retrying";
    static final int MAX_NARROWED_RETRIES = 3;
    private static final Duration[] NARROWED_RETRY_BACKOFF =
            new Duration[] {Duration.ofMinutes(2), Duration.ofMinutes(5), Duration.ofMinutes(10)};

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
    private final TransactionTemplate requiresNew;
    private final VkAccountIncidentJdbc incidents;
    private final OutboxJdbc outbox;
    private final VkTokenMetrics metrics;
    private final Clock clock;

    public VkIdUserTokenRefresher(
            VkChannelConnectProperties properties,
            SocialAccountRepository accounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            RestClient http) {
        this(properties, accounts, keys, crypto, http, null, null, null, null);
    }

    public VkIdUserTokenRefresher(
            VkChannelConnectProperties properties,
            SocialAccountRepository accounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            RestClient http,
            PlatformTransactionManager transactionManager,
            VkAccountIncidentJdbc incidents,
            OutboxJdbc outbox) {
        this(properties, accounts, keys, crypto, http, transactionManager, incidents, outbox, null);
    }

    public VkIdUserTokenRefresher(
            VkChannelConnectProperties properties,
            SocialAccountRepository accounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            RestClient http,
            PlatformTransactionManager transactionManager,
            VkAccountIncidentJdbc incidents,
            OutboxJdbc outbox,
            VkTokenMetrics metrics) {
        this(
                properties,
                accounts,
                keys,
                crypto,
                http,
                transactionManager,
                incidents,
                outbox,
                metrics,
                Clock.systemUTC());
    }

    VkIdUserTokenRefresher(
            VkChannelConnectProperties properties,
            SocialAccountRepository accounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            RestClient http,
            PlatformTransactionManager transactionManager,
            VkAccountIncidentJdbc incidents,
            OutboxJdbc outbox,
            VkTokenMetrics metrics,
            Clock clock) {
        this.properties = properties;
        this.accounts = accounts;
        this.keys = keys;
        this.crypto = crypto;
        this.http = http;
        this.incidents = incidents;
        this.outbox = outbox;
        this.metrics = metrics == null ? VkTokenMetrics.noop() : metrics;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        if (transactionManager == null) {
            this.requiresNew = null;
        } else {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNew = template;
        }
    }

    /** Expected OAuth denials are reported only after committing the isolated refresh transaction. */
    public static final class RefreshBlocked extends IllegalStateException {
        private final String reason;

        private RefreshBlocked(String reason, String message) {
            super(message);
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    private record RefreshResult(SocialAccountEntity account, RefreshBlocked blocked) {}

    @Transactional
    public SocialAccountEntity ensureFresh(UUID accountId) {
        RefreshResult result = requiresNew == null
                ? doEnsureFresh(accountId)
                : requiresNew.execute(status -> doEnsureFresh(accountId));
        if (result.blocked() != null) throw result.blocked();
        return result.account();
    }

    private RefreshResult doEnsureFresh(UUID accountId) {
        if (accountId == null) {
            return new RefreshResult(null, null);
        }
        SocialAccountEntity account = accounts.findByIdForUpdate(accountId).orElse(null);
        if (account == null) {
            return new RefreshResult(null, null);
        }
        if (VkScopeLedger.REAUTH_REQUIRED.equals(account.getConnectionState())
                || "reauth_required".equals(account.getStatus())) {
            return new RefreshResult(account, null);
        }
        if (account.isRefreshUncertain()) {
            log.warn(
                    "vk.token.refresh.failed socialAccountId={} reason=refresh_uncertain tokenVersion={}",
                    account.getId(),
                    account.getTokenVersion());
            metrics.recordRefresh("unknown", "skipped", null);
            metrics.recordFailure("unknown", "refresh_uncertain");
            return new RefreshResult(account, null);
        }
        if (!shouldRefresh(account)) {
            return new RefreshResult(account, null);
        }
        String refresh = unseal(account.getWorkspaceId(), account.getRefreshTokenEnc());
        if (refresh == null || refresh.isBlank()) {
            return new RefreshResult(account, null);
        }
        int versionBefore = account.getTokenVersion();
        VkRefreshStrategy strategy;
        try {
            strategy = properties.refreshStrategy();
        } catch (IllegalArgumentException ex) {
            log.warn(
                    "vk.token.refresh.failed socialAccountId={} reason=unknown_strategy tokenVersion={}",
                    account.getId(),
                    versionBefore);
            metrics.recordRefresh("unknown", "failure", null);
            metrics.recordFailure("unknown", "unknown_strategy");
            throw new IllegalStateException("Unknown VK ID refresh strategy");
        }
        log.info(
                "vk.token.refresh.started socialAccountId={} tokenVersion={} strategy={}",
                account.getId(),
                versionBefore,
                strategy.name());
        String state = randomState();
        String requestedScope = strategy.sendsScope() ? scopeForRefresh(account, properties.vkScopes()) : null;
        String redirectUri =
                VkIdRefreshRequest.resolveRedirectUri(account.getOauthRedirectUri(), properties.vkRedirectUri());
        long started = System.nanoTime();
        RefreshAttempt attempt =
                postRefresh(refresh, account.getDeviceId(), state, requestedScope, strategy, redirectUri);
        java.time.Duration elapsed = java.time.Duration.ofNanos(System.nanoTime() - started);
        if (attempt.uncertain) {
            account.setRefreshUncertain(true);
            account.setConnectionState(VkScopeLedger.TEMPORARILY_BLOCKED);
            account.setConnectionReason("refresh_timeout");
            account.setUpdatedAt(Instant.now());
            accounts.save(account);
            if (incidents != null) {
                incidents.markRefreshUncertain(account.getId(), Instant.now().plus(1, ChronoUnit.HOURS));
            }
            log.warn(
                    "vk.token.refresh.failed socialAccountId={} reason=timeout tokenVersion={} strategy={}",
                    account.getId(),
                    versionBefore,
                    strategy.name());
            metrics.recordRefresh(strategy.name(), "failure", elapsed);
            metrics.recordFailure(strategy.name(), "timeout");
            auditRefresh(account, versionBefore, requestedScope, null, "refresh_timeout");
            return new RefreshResult(
                    account, new RefreshBlocked("refresh_timeout", "OAuth token refresh timed out for vk"));
        }
        if (attempt.failure != null) {
            logFailure(account, attempt.failure, strategy);
            if (attempt.invalidGrant) {
                account.setStatus("reauth_required");
                account.setConnectionState(VkScopeLedger.REAUTH_REQUIRED);
                account.setConnectionReason("invalid_grant");
                account.setPublishingPaused(true);
                account.setUpdatedAt(Instant.now());
                accounts.save(account);
                auditRefresh(account, versionBefore, requestedScope, null, "invalid_grant");
                pauseAndNotify(account, "invalid_grant", "VK ID refresh token is no longer valid");
            }
            metrics.recordRefresh(strategy.name(), "failure", elapsed);
            metrics.recordFailure(strategy.name(), failureReason(attempt));
            if (attempt.invalidGrant)
                return new RefreshResult(
                        account, new RefreshBlocked("invalid_grant", attempt.failure.error.getMessage()));
            throw attempt.failure.error;
        }
        JsonNode body = attempt.body;
        String echoed = text(body, "state");
        if (echoed == null || !echoed.equals(state)) {
            metrics.recordRefresh(strategy.name(), "failure", elapsed);
            metrics.recordFailure(strategy.name(), "state_mismatch");
            throw new IllegalStateException("OAuth state mismatch for vk");
        }
        String access = text(body, "access_token");
        if (access == null || access.isBlank()) {
            metrics.recordRefresh(strategy.name(), "failure", elapsed);
            metrics.recordFailure(strategy.name(), "empty");
            throw new IllegalStateException("OAuth token exchange failed for vk");
        }
        SocialAccountEntity locked = accounts.findById(accountId).orElse(account);
        if (locked.getTokenVersion() != versionBefore) {
            log.info(
                    "vk.token.refresh.succeeded socialAccountId={} tokenVersion={} stale=true strategy={}",
                    locked.getId(),
                    locked.getTokenVersion(),
                    strategy.name());
            metrics.recordRefresh(strategy.name(), "stale", elapsed);
            return new RefreshResult(locked, null);
        }
        String[] returnedScopes = parseScopes(body);
        String rotated = text(body, "refresh_token");
        long expiresIn = body.path("expires_in").asLong(3600);
        Instant now = clock.instant();
        String[] previousScopes = VkScopeLedger.previousGrant(locked);
        if (VkScopeLedger.isNarrowedRefreshGrant(previousScopes, returnedScopes)) {
            return handleNarrowedRefresh(
                    locked, versionBefore, access, rotated, expiresIn, returnedScopes, attempt, strategy, elapsed, now);
        }
        boolean recoveredFromNarrowed = locked.getRefreshRetryCount() > 0 && returnedScopes != null;
        locked.setAccessTokenEnc(seal(locked.getWorkspaceId(), access));
        if (rotated != null && !rotated.isBlank()) {
            locked.setRefreshTokenEnc(seal(locked.getWorkspaceId(), rotated));
        }
        locked.setTokenExpiresAt(now.plusSeconds(expiresIn));
        locked.setTokenVersion(versionBefore + 1);
        locked.setLastRefreshAt(now);
        locked.setRefreshUncertain(false);
        locked.setRefreshRetryCount(0);
        locked.setRefreshRetryAfter(null);
        boolean wasPaused = locked.isPublishingPaused();
        VkScopeLedger.Outcome outcome = VkScopeLedger.applyRefresh(locked, returnedScopes, now);
        locked.setUpdatedAt(now);
        SocialAccountEntity saved = accounts.save(locked);
        log.info(
                "vk.token.refresh.succeeded socialAccountId={} requestedScope={} returnedScope={} scopesConfirmed={} tokenVersion={} scenario={} strategy={}",
                saved.getId(),
                scopeLabel(attempt.sentScope),
                returnedScopes == null ? "absent" : String.join(" ", returnedScopes),
                saved.isScopesConfirmed(),
                saved.getTokenVersion(),
                outcome.scenario(),
                strategy.name());
        if (recoveredFromNarrowed) {
            log.info(
                    "vk.token.refresh.scope_recovered socialAccountId={} tokenVersion={} strategy={}",
                    saved.getId(),
                    saved.getTokenVersion(),
                    strategy.name());
            metrics.recordScopeNarrowed("recovered");
        }
        if (returnedScopes != null) {
            log.info(
                    "vk.token.scopes.changed socialAccountId={} lost={} restored={} connectionState={}",
                    saved.getId(),
                    String.join(" ", outcome.lostScopes()),
                    String.join(" ", outcome.restoredScopes()),
                    outcome.connectionState());
        }
        auditRefresh(saved, versionBefore, attempt.sentScope, returnedScopes, outcome.scenario());
        applyIncident(saved, outcome, wasPaused);
        String refreshOutcome = recoveredFromNarrowed ? "scope_recovered" : "success";
        if (!saved.isScopesConfirmed()) {
            refreshOutcome = "unconfirmed";
        } else if (outcome.lostScopes() != null && outcome.lostScopes().length > 0) {
            refreshOutcome = "scope_loss";
            for (String lost : outcome.lostScopes()) {
                metrics.recordScopeLoss(lost);
            }
        }
        metrics.recordRefresh(strategy.name(), refreshOutcome, elapsed);
        return new RefreshResult(saved, null);
    }

    /**
     * Handles a VK ID refresh that returned a narrowed scope list (e.g. {@code vkid.personal_info}
     * only). Per VK ID docs the previous token pair is invalidated immediately on exchange, so the
     * new pair and actual scopes are always persisted, publishing is temporarily paused with
     * {@code refresh_scope_narrowed_retrying}, and retries with the rotated refresh token are
     * scheduled at 2m, 5m, and 10m before transitioning to {@code REAUTH_REQUIRED}.
     */
    private RefreshResult handleNarrowedRefresh(
            SocialAccountEntity locked,
            int versionBefore,
            String accessToken,
            String rotatedRefreshToken,
            long expiresIn,
            String[] returnedScopes,
            RefreshAttempt attempt,
            VkRefreshStrategy strategy,
            Duration elapsed,
            Instant now) {
        locked.setAccessTokenEnc(seal(locked.getWorkspaceId(), accessToken));
        if (rotatedRefreshToken != null && !rotatedRefreshToken.isBlank()) {
            locked.setRefreshTokenEnc(seal(locked.getWorkspaceId(), rotatedRefreshToken));
        }
        locked.setTokenExpiresAt(now.plusSeconds(expiresIn));
        locked.setTokenVersion(versionBefore + 1);
        locked.setLastRefreshAt(now);
        locked.setRefreshUncertain(false);
        int nextRetryCount = locked.getRefreshRetryCount() + 1;
        boolean finalLoss = nextRetryCount > MAX_NARROWED_RETRIES;

        if (!finalLoss) {
            Instant retryAfter = now.plus(backoffForRetry(nextRetryCount));
            locked.setRefreshRetryCount(nextRetryCount);
            locked.setRefreshRetryAfter(retryAfter);
            VkScopeLedger.Outcome outcome = VkScopeLedger.applyNarrowedRetrying(
                    locked, returnedScopes, REASON_REFRESH_SCOPE_NARROWED_RETRYING, now);
            locked.setUpdatedAt(now);
            SocialAccountEntity saved = accounts.save(locked);
            log.warn(
                    "vk.token.refresh.scope_narrowed_retrying socialAccountId={} requestedScope={} returnedScope={} lost={} retryCount={} retryAfter={} tokenVersion={} strategy={}",
                    saved.getId(),
                    scopeLabel(attempt.sentScope),
                    String.join(" ", returnedScopes),
                    String.join(" ", outcome.lostScopes()),
                    nextRetryCount,
                    retryAfter,
                    saved.getTokenVersion(),
                    strategy.name());
            auditRefresh(saved, versionBefore, attempt.sentScope, returnedScopes, outcome.scenario());
            metrics.recordRefresh(strategy.name(), "scope_narrowed_retrying", elapsed);
            metrics.recordScopeNarrowed("retrying");
            return new RefreshResult(saved, null);
        }

        locked.setRefreshRetryCount(nextRetryCount);
        locked.setRefreshRetryAfter(null);
        VkScopeLedger.Outcome outcome = VkScopeLedger.applyRefresh(locked, returnedScopes, now);
        locked.setStatus("reauth_required");
        locked.setConnectionState(VkScopeLedger.REAUTH_REQUIRED);
        locked.setConnectionReason(REASON_REFRESH_SCOPE_NARROWED);
        locked.setPublishingPaused(true);
        locked.setUpdatedAt(now);
        SocialAccountEntity saved = accounts.save(locked);
        log.warn(
                "vk.token.refresh.scope_narrowed_final socialAccountId={} requestedScope={} returnedScope={} lost={} retryCount={} tokenVersion={} strategy={}",
                saved.getId(),
                scopeLabel(attempt.sentScope),
                String.join(" ", returnedScopes),
                String.join(" ", outcome.lostScopes()),
                nextRetryCount,
                saved.getTokenVersion(),
                strategy.name());
        auditRefresh(saved, versionBefore, attempt.sentScope, returnedScopes, REASON_REFRESH_SCOPE_NARROWED);
        pauseAndNotify(saved, REASON_REFRESH_SCOPE_NARROWED, VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);
        metrics.recordRefresh(strategy.name(), "scope_loss", elapsed);
        metrics.recordFailure(strategy.name(), REASON_REFRESH_SCOPE_NARROWED);
        metrics.recordScopeNarrowed("final_loss");
        for (String lost : outcome.lostScopes()) {
            metrics.recordScopeLoss(lost);
        }
        return new RefreshResult(
                saved,
                new RefreshBlocked(
                        REASON_REFRESH_SCOPE_NARROWED, "VK ID token refresh returned narrowed scopes after retries"));
    }

    static Duration backoffForRetry(int retryCount) {
        int index = Math.max(0, Math.min(retryCount - 1, NARROWED_RETRY_BACKOFF.length - 1));
        return NARROWED_RETRY_BACKOFF[index];
    }

    private void auditRefresh(
            SocialAccountEntity account, int before, String requested, String[] returned, String outcome) {
        if (incidents != null)
            incidents.recordRefresh(
                    account.getWorkspaceId(),
                    account.getId(),
                    before,
                    account.getTokenVersion(),
                    requested,
                    returned,
                    account.getLastKnownScopes(),
                    account.getLostScopes(),
                    outcome,
                    returned != null && account.isScopesConfirmed(),
                    account.isPublishingPaused() || account.isRefreshUncertain());
    }

    private static String failureReason(RefreshAttempt attempt) {
        if (attempt == null) {
            return "http";
        }
        if (attempt.invalidGrant) {
            return "invalid_grant";
        }
        if (attempt.invalidScope) {
            return "invalid_scope";
        }
        if (attempt.failure != null && "config".equals(attempt.failure.errorCode())) {
            return "config";
        }
        if (attempt.failure != null && "empty".equals(attempt.failure.errorCode())) {
            return "empty";
        }
        return "http";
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
        if (fresh.isRefreshUncertain()) throw new RefreshBlocked("refresh_timeout", "VK refresh outcome uncertain");
        if (VkScopeLedger.REAUTH_REQUIRED.equals(fresh.getConnectionState())
                || "reauth_required".equals(fresh.getStatus())) {
            String reason = fresh.getConnectionReason() != null
                            && !fresh.getConnectionReason().isBlank()
                    ? fresh.getConnectionReason()
                    : "invalid_grant";
            throw new RefreshBlocked(reason, "VK authorization required");
        }
        String token = unseal(fresh.getWorkspaceId(), fresh.getAccessTokenEnc());
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        boolean rotated = fresh.getTokenVersion() != versionBefore;
        return Optional.of(new RefreshedAccess(token, rotated, copyScopes(fresh.getScopes()), fresh.getTokenVersion()));
    }

    private void applyIncident(SocialAccountEntity account, VkScopeLedger.Outcome outcome, boolean wasPaused) {
        // A historical denial remains in force but is not a new loss or restoration.
        if (!account.isScopesConfirmed()) {
            return;
        }
        if (outcome.wallLost() || VkScopeLedger.MISSING_REQUIRED_SCOPES.equals(outcome.connectionState())) {
            log.warn(
                    "vk.token.scopes.lost socialAccountId={} lost={} connectionState={}",
                    account.getId(),
                    String.join(" ", outcome.lostScopes()),
                    outcome.connectionState());
            pauseAndNotify(account, "missing_required_scopes", VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);
            return;
        }
        if (outcome.photosLost() || VkScopeLedger.PARTIAL_PERMISSIONS.equals(outcome.connectionState())) {
            log.warn(
                    "vk.token.scopes.lost socialAccountId={} lost={} connectionState={}",
                    account.getId(),
                    String.join(" ", outcome.lostScopes()),
                    outcome.connectionState());
            // Only the publisher knows which variant still needs a VK upload after cache lookup.
            notifyOnce(account, "partial_permissions", outcome.lostScopes());
            log.info("vk.account.permissions.partial socialAccountId={}", account.getId());
            return;
        }
        if (("A_RESTORED".equals(outcome.scenario()) || "A".equals(outcome.scenario()))
                && VkScopeLedger.hasScope(account.getScopes(), VkScopeLedger.WALL)
                && (wasPaused || outcome.restoredScopes().length > 0 || account.getScopeIncidentKey() != null)) {
            if (incidents != null) {
                incidents.restoreChannelsAfterWall(account.getId());
                incidents.resumeWaitingPermissions(account.getId(), account.getScopes(), false);
                incidents.clearIncidentNotification(account.getId());
            }
            account.setScopeIncidentKey(null);
            accounts.save(account);
            log.info("vk.token.scopes.restored socialAccountId={}", account.getId());
            log.info("vk.account.publishing.resumed socialAccountId={}", account.getId());
        }
    }

    private void pauseAndNotify(SocialAccountEntity account, String reason, String message) {
        if (incidents != null) {
            incidents.parkWaitingPermissions(account.getId(), reason, message);
        }
        notifyOnce(account, reason, account.getLostScopes());
        log.info("vk.account.publishing.paused socialAccountId={} reason={}", account.getId(), reason);
    }

    private void notifyOnce(SocialAccountEntity account, String reason, String[] lost) {
        String incidentKey = reason + ":" + account.getTokenVersion();
        boolean claimed = incidents == null || incidents.claimIncidentNotification(account.getId(), incidentKey);
        if (!claimed || outbox == null) {
            return;
        }
        String payload = "{\"workspaceId\":\""
                + account.getWorkspaceId()
                + "\",\"socialAccountId\":\""
                + account.getId()
                + "\",\"reason\":\""
                + reason
                + "\",\"lostScopes\":\""
                + String.join(" ", lost == null ? new String[0] : lost)
                + "\"}";
        outbox.append("social_account", account.getId(), "social_account.permissions_lost", payload);
        account.setScopeIncidentKey(incidentKey);
    }

    private boolean shouldRefresh(SocialAccountEntity account) {
        if (!isVkIdUserToken(account)) {
            return false;
        }
        Instant now = clock.instant();
        Instant retryAfter = account.getRefreshRetryAfter();
        if (retryAfter != null && now.isBefore(retryAfter)) {
            return false;
        }
        if (account.getRefreshRetryCount() > 0 && retryAfter != null) {
            return true;
        }
        Instant expiresAt = account.getTokenExpiresAt();
        if (expiresAt == null) {
            return false;
        }
        return !expiresAt.isAfter(now.plus(15, ChronoUnit.MINUTES));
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
     * Posts the refresh with exactly one strategy. A VK ID refresh token is single-use, so this
     * method never retries the same refresh token after a timeout, after {@code invalid_scope}, or
     * with a different strategy.
     */
    private RefreshAttempt postRefresh(
            String refreshToken,
            String deviceId,
            String state,
            String scope,
            VkRefreshStrategy strategy,
            String redirectUri) {
        return executeRefresh(refreshToken, deviceId, state, scope, strategy, redirectUri);
    }

    private RefreshAttempt executeRefresh(
            String refreshToken,
            String deviceId,
            String state,
            String scope,
            VkRefreshStrategy strategy,
            String redirectUri) {
        VkIdRefreshRequest.Prepared prepared;
        try {
            prepared = VkIdRefreshRequest.prepare(
                    strategy,
                    properties.vkTokenUri(),
                    properties.vkClientId(),
                    deviceId,
                    state,
                    refreshToken,
                    scope,
                    redirectUri);
        } catch (RuntimeException ex) {
            Failure failure = new Failure(
                    new IllegalStateException("OAuth token refresh is not configured for vk"), null, false, "config");
            return RefreshAttempt.failed(failure, false, false);
        }
        try {
            JsonNode body = http.post()
                    .uri(prepared.uri())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(prepared.body())
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null || body.hasNonNull("error") || body.has("error_code")) {
                Failure failure = new Failure(
                        new IllegalStateException("OAuth token exchange failed for vk"),
                        null,
                        false,
                        body == null ? "empty" : safeErrorCode(body));
                return RefreshAttempt.failed(failure, isInvalidGrant(body), isInvalidScope(body));
            }
            return RefreshAttempt.ok(body, prepared.sentScope());
        } catch (ResourceAccessException ex) {
            return RefreshAttempt.timeout();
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
            return RefreshAttempt.failed(failure, isInvalidGrant(raw), isInvalidScope(raw));
        }
    }

    private void logFailure(SocialAccountEntity account, Failure failure, VkRefreshStrategy strategy) {
        if (failure.httpStatus != null) {
            log.warn(
                    "vk.token.refresh.failed socialAccountId={} httpStatus={} structured={} strategy={}",
                    account.getId(),
                    failure.httpStatus,
                    failure.structured,
                    strategy.name());
            return;
        }
        log.warn(
                "vk.token.refresh.failed socialAccountId={} error={} strategy={}",
                account.getId(),
                failure.errorCode == null ? "unknown" : failure.errorCode,
                strategy.name());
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

    private static boolean isInvalidGrant(JsonNode body) {
        return body != null
                && body.hasNonNull("error")
                && body.get("error").isTextual()
                && "invalid_grant".equals(body.get("error").asText());
    }

    private static boolean isInvalidGrant(String raw) {
        if (raw == null || raw.isBlank() || !raw.trim().startsWith("{")) {
            return false;
        }
        try {
            return isInvalidGrant(JSON.readTree(raw));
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

    private static String randomState() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String value = node.get(field).asText();
        return value.isBlank() ? null : value;
    }

    private record RefreshAttempt(
            JsonNode body,
            String sentScope,
            Failure failure,
            boolean invalidScope,
            boolean invalidGrant,
            boolean uncertain) {
        static RefreshAttempt ok(JsonNode body, String sentScope) {
            return new RefreshAttempt(body, sentScope, null, false, false, false);
        }

        static RefreshAttempt failed(Failure failure, boolean invalidGrant, boolean invalidScope) {
            return new RefreshAttempt(null, null, failure, invalidScope, invalidGrant, false);
        }

        static RefreshAttempt timeout() {
            return new RefreshAttempt(null, null, null, false, false, true);
        }
    }

    private record Failure(IllegalStateException error, Integer httpStatus, boolean structured, String errorCode) {}
}
