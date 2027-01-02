package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "social_accounts")
public class SocialAccountEntity extends BaseUuidEntity {

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(nullable = false)
    private String network;

    @Column(name = "external_user_id", nullable = false)
    private String externalUserId;

    @Column(name = "display_name")
    private String displayName;

    @Column(name = "access_token_enc")
    private byte[] accessTokenEnc;

    @Column(name = "refresh_token_enc")
    private byte[] refreshTokenEnc;

    @Column(name = "token_expires_at")
    private Instant tokenExpiresAt;

    @Column(name = "device_id")
    private String deviceId;

    /**
     * {@code redirect_uri} of the original VK ID channel authorization. Refresh falls back to
     * {@code POSTS_CHANNELS_VK_REDIRECT_URI} when this is blank.
     */
    @Column(name = "oauth_redirect_uri")
    private String oauthRedirectUri;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private String[] scopes = new String[0];

    /** Incremented on each successful token issue or refresh. */
    @Column(name = "token_version", nullable = false)
    private int tokenVersion;

    /**
     * True only when the latest token response included {@code scope}. False means the last known
     * scopes are not confirmed for the current token. That is not a revocation.
     */
    @Column(name = "scopes_confirmed", nullable = false)
    private boolean scopesConfirmed;

    /** Scopes requested on the connect URL. Not the same as scopes the provider returned. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "requested_scopes", nullable = false, columnDefinition = "text[]")
    private String[] requestedScopes = new String[0];

    /** Last grant VK listed explicitly. Kept when a later response omits {@code scope}. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "last_known_scopes", nullable = false, columnDefinition = "text[]")
    private String[] lastKnownScopes = new String[0];

    /** Rights present in the previous grant and absent from the latest explicit grant. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "lost_scopes", nullable = false, columnDefinition = "text[]")
    private String[] lostScopes = new String[0];

    @Column(name = "last_refresh_at")
    private Instant lastRefreshAt;

    @Column(name = "last_scope_change_at")
    private Instant lastScopeChangeAt;

    @Column(name = "connection_state", nullable = false)
    private String connectionState = "ACTIVE";

    @Column(name = "connection_reason")
    private String connectionReason;

    @Column(name = "publishing_paused", nullable = false)
    private boolean publishingPaused;

    /**
     * True after a refresh timeout. The previous refresh token must not be sent again until the
     * account is reconnected.
     */
    @Column(name = "refresh_uncertain", nullable = false)
    private boolean refreshUncertain;

    @Column(name = "refresh_retry_count", nullable = false)
    private int refreshRetryCount;

    @Column(name = "refresh_retry_after")
    private Instant refreshRetryAfter;

    @Column(name = "blocked_until")
    private Instant blockedUntil;

    @Column(name = "scope_incident_key")
    private String scopeIncidentKey;

    @Column(nullable = false)
    private String status = "active";

    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "grabber_safe_queue_enabled", nullable = false)
    private boolean grabberSafeQueueEnabled;

    @Column(name = "grabber_daily_limit", nullable = false)
    private int grabberDailyLimit = 400;

    @Column(nullable = false)
    private String timezone = "Europe/Samara";

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    public String getNetwork() {
        return network;
    }

    public void setNetwork(String network) {
        this.network = network;
    }

    public String getExternalUserId() {
        return externalUserId;
    }

    public void setExternalUserId(String externalUserId) {
        this.externalUserId = externalUserId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public byte[] getAccessTokenEnc() {
        return accessTokenEnc;
    }

    public void setAccessTokenEnc(byte[] accessTokenEnc) {
        this.accessTokenEnc = accessTokenEnc;
    }

    public byte[] getRefreshTokenEnc() {
        return refreshTokenEnc;
    }

    public void setRefreshTokenEnc(byte[] refreshTokenEnc) {
        this.refreshTokenEnc = refreshTokenEnc;
    }

    public Instant getTokenExpiresAt() {
        return tokenExpiresAt;
    }

    public void setTokenExpiresAt(Instant tokenExpiresAt) {
        this.tokenExpiresAt = tokenExpiresAt;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    public String getOauthRedirectUri() {
        return oauthRedirectUri;
    }

    public void setOauthRedirectUri(String oauthRedirectUri) {
        this.oauthRedirectUri = oauthRedirectUri;
    }

    public String[] getScopes() {
        return scopes;
    }

    public void setScopes(String[] scopes) {
        this.scopes = scopes == null ? new String[0] : scopes;
    }

    public int getTokenVersion() {
        return tokenVersion;
    }

    public void setTokenVersion(int tokenVersion) {
        this.tokenVersion = tokenVersion;
    }

    public boolean isScopesConfirmed() {
        return scopesConfirmed;
    }

    public void setScopesConfirmed(boolean scopesConfirmed) {
        this.scopesConfirmed = scopesConfirmed;
    }

    public String[] getRequestedScopes() {
        return requestedScopes;
    }

    public void setRequestedScopes(String[] requestedScopes) {
        this.requestedScopes = requestedScopes == null ? new String[0] : requestedScopes;
    }

    public String[] getLastKnownScopes() {
        return lastKnownScopes;
    }

    public void setLastKnownScopes(String[] lastKnownScopes) {
        this.lastKnownScopes = lastKnownScopes == null ? new String[0] : lastKnownScopes;
    }

    public String[] getLostScopes() {
        return lostScopes;
    }

    public void setLostScopes(String[] lostScopes) {
        this.lostScopes = lostScopes == null ? new String[0] : lostScopes;
    }

    public Instant getLastRefreshAt() {
        return lastRefreshAt;
    }

    public void setLastRefreshAt(Instant lastRefreshAt) {
        this.lastRefreshAt = lastRefreshAt;
    }

    public Instant getLastScopeChangeAt() {
        return lastScopeChangeAt;
    }

    public void setLastScopeChangeAt(Instant lastScopeChangeAt) {
        this.lastScopeChangeAt = lastScopeChangeAt;
    }

    public String getConnectionState() {
        return connectionState;
    }

    public void setConnectionState(String connectionState) {
        this.connectionState = connectionState == null || connectionState.isBlank() ? "ACTIVE" : connectionState;
    }

    public String getConnectionReason() {
        return connectionReason;
    }

    public void setConnectionReason(String connectionReason) {
        this.connectionReason = connectionReason;
    }

    public boolean isPublishingPaused() {
        return publishingPaused;
    }

    public void setPublishingPaused(boolean publishingPaused) {
        this.publishingPaused = publishingPaused;
    }

    public boolean isRefreshUncertain() {
        return refreshUncertain;
    }

    public void setRefreshUncertain(boolean refreshUncertain) {
        this.refreshUncertain = refreshUncertain;
    }

    public int getRefreshRetryCount() {
        return refreshRetryCount;
    }

    public void setRefreshRetryCount(int refreshRetryCount) {
        this.refreshRetryCount = Math.max(0, refreshRetryCount);
    }

    public Instant getRefreshRetryAfter() {
        return refreshRetryAfter;
    }

    public void setRefreshRetryAfter(Instant refreshRetryAfter) {
        this.refreshRetryAfter = refreshRetryAfter;
    }

    public Instant getBlockedUntil() {
        return blockedUntil;
    }

    public void setBlockedUntil(Instant blockedUntil) {
        this.blockedUntil = blockedUntil;
    }

    public String getScopeIncidentKey() {
        return scopeIncidentKey;
    }

    public void setScopeIncidentKey(String scopeIncidentKey) {
        this.scopeIncidentKey = scopeIncidentKey;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getLastCheckedAt() {
        return lastCheckedAt;
    }

    public void setLastCheckedAt(Instant lastCheckedAt) {
        this.lastCheckedAt = lastCheckedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public boolean isGrabberSafeQueueEnabled() {
        return grabberSafeQueueEnabled;
    }

    public void setGrabberSafeQueueEnabled(boolean grabberSafeQueueEnabled) {
        this.grabberSafeQueueEnabled = grabberSafeQueueEnabled;
    }

    public int getGrabberDailyLimit() {
        return grabberDailyLimit;
    }

    public void setGrabberDailyLimit(int grabberDailyLimit) {
        this.grabberDailyLimit = grabberDailyLimit;
    }

    public String getTimezone() {
        return timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }
}
