package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
    void narrowedRefreshPersistsNewPairParksTemporarilyAndSchedulesRetry() {
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "narrowed-at", "rt-2", "vkid.personal_info"));

        VkIdUserTokenRefresher refresher = refresher(null, null);
        VkIdUserTokenRefresher.RefreshedAccess first =
                refresher.refreshedAccess(accountId).orElseThrow();

        assertThat(first.accessToken()).isEqualTo("narrowed-at");
        assertThat(first.rotated()).isTrue();
        assertThat(first.tokenVersion()).isEqualTo(11);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("narrowed-at");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("rt-2");
        assertThat(account.getTokenExpiresAt()).isEqualTo(clock.instant().plusSeconds(3600));
        assertThat(account.getScopes()).containsExactly("vkid.personal_info");
        assertThat(account.getLastKnownScopes()).containsExactly("groups", "wall", "photos", "video", "docs");
        assertThat(account.getLostScopes()).containsExactly("groups", "wall", "photos", "video", "docs");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getStatus()).isEqualTo("active");
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        assertThat(account.getConnectionReason())
                .isEqualTo(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED_RETRYING);
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);
        assertThat(account.getRefreshRetryAfter()).isEqualTo(clock.instant().plus(Duration.ofMinutes(2)));
        assertThat(meterRegistry
                        .get(VkTokenMetrics.SCOPE_NARROWED_TOTAL)
                        .tag("outcome", "retrying")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(metrics.hasOnlyLowCardinalityLabels()).isTrue();

        // Call during backoff window must NOT issue another refresh request
        clock.advance(Duration.ofMinutes(1));
        VkIdUserTokenRefresher.RefreshedAccess duringBackoff =
                refresher.refreshedAccess(accountId).orElseThrow();
        assertThat(duringBackoff.accessToken()).isEqualTo("narrowed-at");
        assertThat(duringBackoff.rotated()).isFalse();
        server.verify();
    }

    @Test
    void recoveryOnRetryWithFullScopesResumesWaitingPermissionsAndClearsState() {
        VkAccountIncidentJdbc incidents = mock(VkAccountIncidentJdbc.class);
        AtomicReference<String> retryBody = new AtomicReference<>();
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "narrowed-at", "rt-2", "vkid.personal_info"));
        server.expect(requestTo(TOKEN_URI))
                .andExpect(request -> retryBody.set(request.getBody().toString()))
                .andRespond(request -> tokenResponse(request, "recovered-at", "rt-3", FULL_SCOPES));

        VkIdUserTokenRefresher refresher = refresher(incidents, null);
        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);
        assertThat(account.isPublishingPaused()).isTrue();

        clock.advance(Duration.ofMinutes(2));
        VkIdUserTokenRefresher.RefreshedAccess recovered =
                refresher.refreshedAccess(accountId).orElseThrow();

        assertThat(form(retryBody.get(), "refresh_token")).isEqualTo("rt-2");
        assertThat(form(retryBody.get(), "scope")).contains("wall", "groups", "photos", "video", "docs");
        assertThat(recovered.accessToken()).isEqualTo("recovered-at");
        assertThat(recovered.rotated()).isTrue();
        assertThat(recovered.tokenVersion()).isEqualTo(12);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("recovered-at");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("rt-3");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.getScopes()).containsExactly("groups", "wall", "photos", "video", "docs");
        assertThat(account.getLostScopes()).isEmpty();
        assertThat(account.getRefreshRetryCount()).isEqualTo(0);
        assertThat(account.getRefreshRetryAfter()).isNull();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.ACTIVE);
        assertThat(account.getConnectionReason()).isNull();
        assertThat(account.isPublishingPaused()).isFalse();
        verify(incidents).restoreChannelsAfterWall(accountId);
        verify(incidents).resumeWaitingPermissions(eq(accountId), any(), eq(false));
        verify(incidents).clearIncidentNotification(accountId);
        assertThat(meterRegistry
                        .get(VkTokenMetrics.SCOPE_NARROWED_TOTAL)
                        .tag("outcome", "recovered")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        server.verify();
    }

    @Test
    void exhaustedRetriesAfter2m5m10mBackoffMarksReauthRequiredWithOneNotification() {
        VkAccountIncidentJdbc incidents = mock(VkAccountIncidentJdbc.class);
        OutboxJdbc outbox = mock(OutboxJdbc.class);
        when(incidents.claimIncidentNotification(eq(accountId), any())).thenReturn(true);

        // Initial narrowed refresh (t=0): retry #1 scheduled at t+2m
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-1", "rt-2", "vkid.personal_info"));
        // Retry #1 (t+2m): retry #2 scheduled at t+7m (+5m)
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-2", "rt-3", "vkid.personal_info"));
        // Retry #2 (t+7m): retry #3 scheduled at t+17m (+10m)
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-3", "rt-4", "vkid.personal_info"));
        // Retry #3 (t+17m): retries exhausted -> REAUTH_REQUIRED
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "bad-at-4", "rt-5", "vkid.personal_info"));

        VkIdUserTokenRefresher refresher = refresher(incidents, outbox);

        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);
        assertThat(account.getRefreshRetryAfter()).isEqualTo(clock.instant().plus(Duration.ofMinutes(2)));
        assertThat(account.getTokenVersion()).isEqualTo(11);
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        verify(outbox, never()).append(any(), any(), any(), any());

        clock.advance(Duration.ofMinutes(2));
        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(2);
        assertThat(account.getRefreshRetryAfter()).isEqualTo(clock.instant().plus(Duration.ofMinutes(5)));
        assertThat(account.getTokenVersion()).isEqualTo(12);
        verify(outbox, never()).append(any(), any(), any(), any());

        clock.advance(Duration.ofMinutes(5));
        refresher.ensureFresh(accountId);
        assertThat(account.getRefreshRetryCount()).isEqualTo(3);
        assertThat(account.getRefreshRetryAfter()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(account.getTokenVersion()).isEqualTo(13);
        verify(outbox, never()).append(any(), any(), any(), any());

        clock.advance(Duration.ofMinutes(10));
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
        assertThat(account.getTokenVersion()).isEqualTo(14);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("bad-at-4");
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
        server.verify();
    }

    @Test
    void mediaScopeNarrowingIsAlsoGuardedAndRecoversOnRetry() {
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "no-media-at", "rt-2", "groups wall"));
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "full-media-at", "rt-3", FULL_SCOPES));

        VkIdUserTokenRefresher refresher = refresher(null, null);
        refresher.ensureFresh(accountId);

        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("no-media-at");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("rt-2");
        assertThat(account.getScopes()).containsExactly("groups", "wall");
        assertThat(account.getLostScopes()).containsExactly("photos", "video", "docs");
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        assertThat(account.getRefreshRetryCount()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(2));
        refresher.ensureFresh(accountId);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("full-media-at");
        assertThat(account.getLostScopes()).isEmpty();
        assertThat(account.isPublishingPaused()).isFalse();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.ACTIVE);
        assertThat(account.getRefreshRetryCount()).isEqualTo(0);
        server.verify();
    }

    @Test
    void perAccountIsolationOtherAccountRefreshesNormallyWhenFirstAccountIsNarrowed() {
        UUID secondAccountId = UUID.randomUUID();
        SocialAccountEntity secondAccount = newAccount(
                secondAccountId, clock.instant().plus(Duration.ofMinutes(10)), "acc2-old-at", "acc2-rt-1", 5);
        when(socialAccountRepository.findByIdForUpdate(secondAccountId)).thenReturn(Optional.of(secondAccount));
        when(socialAccountRepository.findById(secondAccountId)).thenReturn(Optional.of(secondAccount));

        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "acc1-narrowed", "acc1-rt-2", "vkid.personal_info"));
        server.expect(requestTo(TOKEN_URI))
                .andRespond(request -> tokenResponse(request, "acc2-new-at", "acc2-rt-2", FULL_SCOPES));

        VkIdUserTokenRefresher refresher = refresher(null, null);
        refresher.ensureFresh(accountId);
        refresher.ensureFresh(secondAccountId);

        assertThat(account.getRefreshRetryCount()).isEqualTo(1);
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);

        assertThat(secondAccount.getRefreshRetryCount()).isEqualTo(0);
        assertThat(secondAccount.getRefreshRetryAfter()).isNull();
        assertThat(secondAccount.isPublishingPaused()).isFalse();
        assertThat(secondAccount.getConnectionState()).isEqualTo(VkScopeLedger.ACTIVE);
        assertThat(secondAccount.getTokenVersion()).isEqualTo(6);
        assertThat(crypto.unseal(dek, secondAccount.getAccessTokenEnc())).isEqualTo("acc2-new-at");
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
            UUID id, Instant expiresAt, String accessToken, String refreshToken, int tokenVersion) {
        SocialAccountEntity entity = new SocialAccountEntity();
        entity.setId(id);
        entity.setWorkspaceId(workspaceId);
        entity.setNetwork("vk");
        entity.setStatus("active");
        entity.setDeviceId("device-1");
        entity.setAccessTokenEnc(crypto.seal(dek, accessToken));
        entity.setRefreshTokenEnc(crypto.seal(dek, refreshToken));
        entity.setTokenExpiresAt(expiresAt);
        entity.setTokenVersion(tokenVersion);
        entity.setScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        entity.setLastKnownScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        entity.setRequestedScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        entity.setScopesConfirmed(true);
        entity.setConnectionState(VkScopeLedger.ACTIVE);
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
                        {"access_token":"%s","refresh_token":"%s","expires_in":3600,"scope":"%s","state":"%s"}
                        """
                                .formatted(accessToken, refreshToken, scope, state),
                        MediaType.APPLICATION_JSON)
                .createResponse(request);
    }

    private static String form(String body, String key) {
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0
                    && URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8)
                            .equals(key)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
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
