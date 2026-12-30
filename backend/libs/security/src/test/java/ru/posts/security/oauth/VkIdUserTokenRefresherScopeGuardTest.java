package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.jdbc.OutboxJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

@ExtendWith(MockitoExtension.class)
class VkIdUserTokenRefresherScopeGuardTest {

    private static final String TOKEN_URI = "https://id.vk.ru/oauth2/auth";
    private static final String REDIRECT = "https://socialposts.ru/app/ws/channels/connect/vk/callback";
    private static final String FULL_SCOPES = "groups wall photos video docs";

    @Mock
    private SocialAccountRepository socialAccountRepository;

    @Mock
    private WorkspaceDataKeyRepository keys;

    private TokenCryptoService crypto;
    private byte[] dek;
    private VkChannelConnectProperties properties;
    private MockRestServiceServer server;
    private RestClient.Builder builder;
    private SimpleMeterRegistry meterRegistry;
    private VkTokenMetrics metrics;
    private MutableClock clock;
    private UUID workspaceId;
    private UUID accountId;
    private SocialAccountEntity account;

    @BeforeEach
    void setUp() {
        crypto = TokenCryptoService.fromKeyMaterial("vk-scope-guard-test");
        dek = crypto.generateDek();
        workspaceId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        WorkspaceDataKeyEntity key = new WorkspaceDataKeyEntity();
        key.setWorkspaceId(workspaceId);
        key.setDekEnc(crypto.wrapDek(dek));
        lenient().when(keys.findById(workspaceId)).thenReturn(Optional.of(key));

        properties = new VkChannelConnectProperties();
        properties.setVkTokenUri(TOKEN_URI);
        properties.setVkAuthorizationUri("https://id.vk.ru/authorize");
        properties.setVkClientId("54917886");
        properties.setVkRedirectUri(REDIRECT);
        properties.setVkScopes(FULL_SCOPES);

        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        meterRegistry = new SimpleMeterRegistry();
        metrics = new VkTokenMetrics(meterRegistry);
        clock = new MutableClock(Instant.parse("2026-12-30T09:45:00Z"));

        account = newAccount(accountId, clock.instant().plus(Duration.ofMinutes(10)), "old-at", "rt-1", 10);
        lenient().when(socialAccountRepository.findByIdForUpdate(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.findById(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void narrowedRefreshKeepsWorkingAccessTokenPersistsRotatedRefreshAndRespectsBackoff() {
        Instant originalExpiry = account.getTokenExpiresAt();
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "narrowed-at", "rt-2", "vkid.personal_info"));

        VkIdUserTokenRefresher refresher = refresher(null, null);
        VkIdUserTokenRefresher.RefreshedAccess first =
                refresher.refreshedAccess(accountId).orElseThrow();

        assertThat(first.accessToken()).isEqualTo("old-at");
        assertThat(first.rotated()).isFalse();
        assertThat(first.tokenVersion()).isEqualTo(10);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("old-at");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("rt-2");
        assertThat(account.getTokenExpiresAt()).isEqualTo(originalExpiry);
        assertThat(account.getScopes()).containsExactly("groups", "wall", "photos", "video", "docs");
        assertThat(account.getLostScopes()).containsExactly("groups", "wall", "photos", "video", "docs");
        assertThat(account.isPublishingPaused()).isFalse();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.ACTIVE);
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);
        assertThat(account.getRefreshRetryAfter()).isEqualTo(clock.instant().plus(Duration.ofMinutes(2)));
        assertThat(meterRegistry
                        .get(VkTokenMetrics.SCOPE_NARROWED_TOTAL)
                        .tag("outcome", "deferred")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(metrics.hasOnlyLowCardinalityLabels()).isTrue();

        // Call during backoff window must NOT issue another refresh request
        clock.advance(Duration.ofMinutes(1));
        VkIdUserTokenRefresher.RefreshedAccess duringBackoff =
                refresher.refreshedAccess(accountId).orElseThrow();
        assertThat(duringBackoff.accessToken()).isEqualTo("old-at");
        assertThat(duringBackoff.rotated()).isFalse();
        server.verify();
    }

    @Test
    void recoveryOnRetryWithFullScopesPersistsNewTokenAndClearsRetryState() {
        AtomicReference<String> retryBody = new AtomicReference<>();
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "narrowed-at", "rt-2", "vkid.personal_info"));
        server.expect(requestTo(TOKEN_URI))
                .andExpect(request -> retryBody.set(request.getBody().toString()))
                .andRespond(request -> tokenResponse(request, "recovered-at", "rt-3", FULL_SCOPES));

        VkIdUserTokenRefresher refresher = refresher(null, null);
        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(2));
        VkIdUserTokenRefresher.RefreshedAccess recovered =
                refresher.refreshedAccess(accountId).orElseThrow();

        assertThat(form(retryBody.get(), "refresh_token")).isEqualTo("rt-2");
        assertThat(form(retryBody.get(), "scope")).contains("wall", "groups", "photos", "video", "docs");
        assertThat(recovered.accessToken()).isEqualTo("recovered-at");
        assertThat(recovered.rotated()).isTrue();
        assertThat(recovered.tokenVersion()).isEqualTo(11);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("recovered-at");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("rt-3");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.getLostScopes()).isEmpty();
        assertThat(account.getRefreshRetryCount()).isEqualTo(0);
        assertThat(account.getRefreshRetryAfter()).isNull();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.ACTIVE);
        assertThat(account.getConnectionReason()).isNull();
        assertThat(account.isPublishingPaused()).isFalse();
        assertThat(meterRegistry
                        .get(VkTokenMetrics.SCOPE_NARROWED_TOTAL)
                        .tag("outcome", "recovered")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        server.verify();
    }

    @Test
    void finalLossAfterExpiryAndExhaustedRetriesMarksReauthRequiredWithExplicitReason() {
        VkAccountIncidentJdbc incidents = mock(VkAccountIncidentJdbc.class);
        OutboxJdbc outbox = mock(OutboxJdbc.class);
        when(incidents.claimIncidentNotification(eq(accountId), any())).thenReturn(true);

        // Attempt 1 (t=0, old token expires at t+10m): deferred, retry at t+2m
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-1", "rt-2", "vkid.personal_info"));
        // Attempt 2 (t+2m, old token still valid): deferred, retry at t+7m
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-2", "rt-3", "vkid.personal_info"));
        // Attempt 3 (t+7m, old token still valid, retryCount reaches 3): deferred until old token expiry (t+10m)
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-3", "rt-4", "vkid.personal_info"));
        // Attempt 4 (t+10m, old token now expired AND retryCount >= MAX): final loss -> REAUTH_REQUIRED
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-4", "rt-5", "vkid.personal_info"));

        VkIdUserTokenRefresher refresher = refresher(incidents, outbox);

        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);
        assertThat(account.isPublishingPaused()).isFalse();

        clock.advance(Duration.ofMinutes(2));
        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(2);
        assertThat(account.isPublishingPaused()).isFalse();

        clock.advance(Duration.ofMinutes(5));
        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(3);
        assertThat(account.getRefreshRetryAfter()).isEqualTo(account.getTokenExpiresAt());
        assertThat(account.isPublishingPaused()).isFalse();

        clock.advance(Duration.ofMinutes(3));
        assertThatThrownBy(() -> refresher.ensureFresh(accountId))
                .isInstanceOf(VkIdUserTokenRefresher.RefreshBlocked.class)
                .satisfies(ex -> assertThat(((VkIdUserTokenRefresher.RefreshBlocked) ex).reason())
                        .isEqualTo(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED));

        assertThat(account.getStatus()).isEqualTo("reauth_required");
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.REAUTH_REQUIRED);
        assertThat(account.getConnectionReason()).isEqualTo(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED);
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getLostScopes()).containsExactly("groups", "wall", "photos", "video", "docs");
        assertThat(account.getRefreshRetryAfter()).isNull();
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("rt-5");
        verify(incidents)
                .parkWaitingPermissions(
                        eq(accountId),
                        eq(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED),
                        eq(VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON));
        verify(outbox).append(eq("social_account"), eq(accountId), eq("social_account.permissions_lost"), any());
        assertThat(meterRegistry
                        .get(VkTokenMetrics.SCOPE_NARROWED_TOTAL)
                        .tag("outcome", "final_loss")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meterRegistry
                        .get(VkTokenMetrics.REFRESH_FAILURES_TOTAL)
                        .tag("reason", "refresh_scope_narrowed")
                        .counter()
                        .count())
                .isEqualTo(1.0);

        // Subsequent refreshedAccess must throw RefreshBlocked with refresh_scope_narrowed without hitting VK ID
        assertThatThrownBy(() -> refresher.refreshedAccess(accountId))
                .isInstanceOf(VkIdUserTokenRefresher.RefreshBlocked.class)
                .satisfies(ex -> assertThat(((VkIdUserTokenRefresher.RefreshBlocked) ex).reason())
                        .isEqualTo(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED));
        server.verify();
    }

    @Test
    void mediaScopeNarrowingIsAlsoGuardedAndRecoversOnRetry() {
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "no-media-at", "rt-2", "groups wall"));
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "full-at", "rt-3", FULL_SCOPES));

        VkIdUserTokenRefresher refresher = refresher(null, null);
        refresher.ensureFresh(accountId);

        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("old-at");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("rt-2");
        assertThat(account.getLostScopes()).containsExactly("photos", "video", "docs");
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(2));
        refresher.ensureFresh(accountId);

        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("full-at");
        assertThat(account.getLostScopes()).isEmpty();
        assertThat(account.getRefreshRetryCount()).isEqualTo(0);
        assertThat(account.isScopesConfirmed()).isTrue();
        server.verify();
    }

    @Test
    void perAccountIsolationOtherAccountRefreshesNormallyWhenFirstAccountIsNarrowed() {
        UUID otherId = UUID.randomUUID();
        SocialAccountEntity other =
                newAccount(otherId, clock.instant().plus(Duration.ofMinutes(5)), "other-old-at", "other-rt-1", 5);
        when(socialAccountRepository.findByIdForUpdate(otherId)).thenReturn(Optional.of(other));
        when(socialAccountRepository.findById(otherId)).thenReturn(Optional.of(other));

        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "narrowed-at", "rt-2", "vkid.personal_info"));
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "other-new-at", "other-rt-2", FULL_SCOPES));

        VkIdUserTokenRefresher refresher = refresher(null, null);
        refresher.ensureFresh(accountId);
        VkIdUserTokenRefresher.RefreshedAccess otherAccess =
                refresher.refreshedAccess(otherId).orElseThrow();

        assertThat(account.getRefreshRetryCount()).isEqualTo(1);
        assertThat(otherAccess.accessToken()).isEqualTo("other-new-at");
        assertThat(otherAccess.rotated()).isTrue();
        assertThat(other.getRefreshRetryCount()).isEqualTo(0);
        assertThat(other.getConnectionState()).isEqualTo(VkScopeLedger.ACTIVE);
        assertThat(other.isScopesConfirmed()).isTrue();
        assertThat(other.isPublishingPaused()).isFalse();
        server.verify();
    }

    private VkIdUserTokenRefresher refresher(VkAccountIncidentJdbc incidents, OutboxJdbc outbox) {
        return new VkIdUserTokenRefresher(
                properties,
                socialAccountRepository,
                keys,
                crypto,
                builder.build(),
                null,
                incidents,
                outbox,
                metrics,
                clock);
    }

    private SocialAccountEntity newAccount(
            UUID id, Instant expiresAt, String accessToken, String refreshToken, int version) {
        SocialAccountEntity entity = new SocialAccountEntity();
        entity.setId(id);
        entity.setWorkspaceId(workspaceId);
        entity.setNetwork("vk");
        entity.setDeviceId("device-1");
        entity.setOauthRedirectUri(REDIRECT);
        entity.setTokenExpiresAt(expiresAt);
        entity.setAccessTokenEnc(crypto.seal(dek, accessToken));
        entity.setRefreshTokenEnc(crypto.seal(dek, refreshToken));
        entity.setScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        entity.setLastKnownScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        entity.setRequestedScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        entity.setScopesConfirmed(true);
        entity.setTokenVersion(version);
        return entity;
    }

    private static org.springframework.http.client.ClientHttpResponse tokenResponse(
            org.springframework.http.client.ClientHttpRequest request,
            String accessToken,
            String refreshToken,
            String scope)
            throws java.io.IOException {
        String state = form(request.getBody().toString(), "state");
        return withSuccess(
                        """
                        {"access_token":"%s","refresh_token":"%s","expires_in":3600,"state":"%s","scope":"%s"}
                        """
                                .formatted(accessToken, refreshToken, state, scope),
                        MediaType.APPLICATION_JSON)
                .createResponse(request);
    }

    private static String form(String body, String key) {
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(key)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant start) {
            this.current = start;
        }

        void advance(Duration delta) {
            this.current = this.current.plus(delta);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
