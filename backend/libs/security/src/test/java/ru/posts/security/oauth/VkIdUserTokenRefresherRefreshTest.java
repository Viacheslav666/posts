package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

@ExtendWith(MockitoExtension.class)
class VkIdUserTokenRefresherRefreshTest {

    private static final String TOKEN_URI = "https://id.vk.ru/oauth2/auth";
    private static final String REDIRECT = "https://socialposts.ru/app/ws/channels/connect/vk/callback";

    @Mock
    private SocialAccountRepository socialAccountRepository;

    @Mock
    private WorkspaceDataKeyRepository keys;

    private TokenCryptoService crypto;
    private byte[] dek;
    private VkChannelConnectProperties properties;
    private MockRestServiceServer server;
    private RestClient.Builder builder;
    private UUID accountId;
    private UUID workspaceId;
    private SocialAccountEntity account;

    @BeforeEach
    void setUp() {
        crypto = TokenCryptoService.fromKeyMaterial("vk-refresh-scope-test");
        dek = crypto.generateDek();
        workspaceId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        WorkspaceDataKeyEntity key = new WorkspaceDataKeyEntity();
        key.setWorkspaceId(workspaceId);
        key.setDekEnc(crypto.wrapDek(dek));
        when(keys.findById(workspaceId)).thenReturn(Optional.of(key));

        properties = new VkChannelConnectProperties();
        properties.setVkTokenUri(TOKEN_URI);
        properties.setVkAuthorizationUri("https://id.vk.ru/authorize");
        properties.setVkClientId("54917886");
        properties.setVkRedirectUri(REDIRECT);
        properties.setVkScopes("groups wall photos video docs");

        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();

        account = new SocialAccountEntity();
        account.setId(accountId);
        account.setWorkspaceId(workspaceId);
        account.setNetwork("vk");
        account.setDeviceId("device-9");
        account.setOauthRedirectUri(REDIRECT);
        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        account.setRefreshTokenEnc(crypto.seal(dek, "old-rt"));
        account.setAccessTokenEnc(crypto.seal(dek, "old-at"));
        account.setScopes(new String[] {"groups", "wall", "photos", "vkid.personal_info"});
        account.setLastKnownScopes(new String[] {"groups", "wall", "photos", "vkid.personal_info"});
        account.setRequestedScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        account.setScopesConfirmed(true);
        account.setTokenVersion(33);
        lenient().when(socialAccountRepository.findByIdForUpdate(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.findById(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void defaultLegacyRefreshSendsWallAndGroups() {
        properties.setVkRefreshStrategy(null);
        AtomicReference<String> body = new AtomicReference<>();
        server.expect(requestTo(TOKEN_URI))
                .andExpect(request -> body.set(request.getBody().toString()))
                .andRespond(request -> successFromBody(request, "groups wall photos video docs"));

        SocialAccountEntity fresh = refresher().ensureFresh(accountId);

        assertThat(form(body.get(), "scope")).contains("wall");
        assertThat(form(body.get(), "scope")).contains("groups");
        assertThat(fresh.getScopes()).contains("wall", "groups");
        assertThat(fresh.isScopesConfirmed()).isTrue();
        server.verify();
    }

    @Test
    void sdkCompatibleRefreshSendsWallAndGroupsInTheQuery() {
        properties.setVkRefreshStrategy("SDK_COMPATIBLE");
        AtomicReference<String> uri = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        server.expect(request -> {
                    uri.set(request.getURI().toString());
                    body.set(request.getBody().toString());
                })
                .andRespond(request -> successFromQuery(request, "groups wall photos video docs"));

        refresher().ensureFresh(accountId);

        assertThat(query(uri.get(), "scope")).contains("wall");
        assertThat(query(uri.get(), "scope")).contains("groups");
        assertThat(body.get()).isEqualTo("refresh_token=old-rt");
        server.verify();
    }

    @Test
    void sdkCompatiblePersonalInfoResponsePersistsNewPairParksAndSchedulesRetry() {
        properties.setVkRefreshStrategy("SDK_COMPATIBLE");
        AtomicReference<String> uri = new AtomicReference<>();
        server.expect(request -> uri.set(request.getURI().toString()))
                .andRespond(request -> successFromQuery(request, "vkid.personal_info"));

        SocialAccountEntity fresh = refresher().ensureFresh(accountId);

        assertThat(query(uri.get(), "scope")).contains("wall");
        assertThat(query(uri.get(), "scope")).contains("groups");
        assertThat(crypto.unseal(dek, fresh.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(crypto.unseal(dek, fresh.getRefreshTokenEnc())).isEqualTo("new-rt");
        assertThat(fresh.getScopes()).containsExactly("vkid.personal_info");
        assertThat(fresh.getLastKnownScopes()).contains("wall", "groups");
        assertThat(fresh.getLostScopes()).containsExactly("groups", "wall", "photos");
        assertThat(fresh.isScopesConfirmed()).isTrue();
        assertThat(fresh.isPublishingPaused()).isTrue();
        assertThat(fresh.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        assertThat(fresh.getConnectionReason())
                .isEqualTo(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED_RETRYING);
        assertThat(fresh.getTokenVersion()).isEqualTo(34);
        assertThat(fresh.getRefreshRetryCount()).isEqualTo(1);
        assertThat(fresh.getRefreshRetryAfter()).isNotNull();
        server.verify();
    }

    @Test
    void omittedScopeOnRefreshKeepsPublishingGrant() {
        properties.setVkRefreshStrategy("NO_SCOPE");
        server.expect(requestTo(TOKEN_URI)).andRespond(request -> withSuccess(
                        """
                        {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"state":"%s"}
                        """
                                .formatted(form(request.getBody().toString(), "state")),
                        MediaType.APPLICATION_JSON)
                .createResponse(request));

        SocialAccountEntity fresh = refresher().ensureFresh(accountId);

        assertThat(fresh.getScopes()).contains("wall", "groups");
        assertThat(fresh.isScopesConfirmed()).isFalse();
        assertThat(fresh.isPublishingPaused()).isFalse();
        server.verify();
    }

    @Test
    void personalInfoOnlyStoredGrantFallsBackToConfiguredPublishingScopes() {
        properties.setVkRefreshStrategy("SDK_COMPATIBLE");
        account.setScopes(new String[] {"vkid.personal_info"});
        account.setLastKnownScopes(new String[] {"vkid.personal_info"});
        account.setRequestedScopes(new String[] {"vkid.personal_info"});
        AtomicReference<String> uri = new AtomicReference<>();
        server.expect(request -> uri.set(request.getURI().toString()))
                .andRespond(request -> successFromQuery(request, "groups wall photos video docs"));

        refresher().ensureFresh(accountId);

        assertThat(query(uri.get(), "scope")).contains("wall");
        assertThat(query(uri.get(), "scope")).contains("groups");
        server.verify();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void commitsExpectedFailureAndDoesNotReuseRefresh(boolean timeout) {
        var manager = org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class);
        var status = new org.springframework.transaction.support.SimpleTransactionStatus();
        when(manager.getTransaction(any())).thenReturn(status);
        server.expect(requestTo(TOKEN_URI)).andRespond(request -> {
            if (timeout) throw new java.net.SocketTimeoutException("timeout");
            return withSuccess("{\"error\":\"invalid_grant\"}", MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
        var service = new VkIdUserTokenRefresher(
                properties, socialAccountRepository, keys, crypto, builder.build(), manager, null, null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.ensureFresh(accountId))
                .isInstanceOf(VkIdUserTokenRefresher.RefreshBlocked.class);
        org.mockito.Mockito.verify(manager).commit(status);
        org.mockito.Mockito.verify(manager, org.mockito.Mockito.never()).rollback(any());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.refreshedAccess(accountId))
                .isInstanceOf(VkIdUserTokenRefresher.RefreshBlocked.class);
        server.verify();
    }

    @Test
    void databaseFailureRollsBack() {
        var manager = org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class);
        var status = new org.springframework.transaction.support.SimpleTransactionStatus();
        when(manager.getTransaction(any())).thenReturn(status);
        server.expect(requestTo(TOKEN_URI))
                .andRespond(withSuccess("{\"error\":\"invalid_grant\"}", MediaType.APPLICATION_JSON));
        when(socialAccountRepository.save(any())).thenThrow(new IllegalStateException("database failure"));
        var service = new VkIdUserTokenRefresher(
                properties, socialAccountRepository, keys, crypto, builder.build(), manager, null, null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.ensureFresh(accountId))
                .hasMessage("database failure");
        org.mockito.Mockito.verify(manager).rollback(status);
        org.mockito.Mockito.verify(manager, org.mockito.Mockito.never()).commit(any());
    }

    private VkIdUserTokenRefresher refresher() {
        return new VkIdUserTokenRefresher(properties, socialAccountRepository, keys, crypto, builder.build());
    }

    private org.springframework.http.client.ClientHttpResponse successFromBody(
            org.springframework.http.client.ClientHttpRequest request, String scope) throws java.io.IOException {
        return success(request, form(request.getBody().toString(), "state"), scope);
    }

    private org.springframework.http.client.ClientHttpResponse successFromQuery(
            org.springframework.http.client.ClientHttpRequest request, String scope) throws java.io.IOException {
        return success(request, query(request.getURI().toString(), "state"), scope);
    }

    private org.springframework.http.client.ClientHttpResponse success(
            org.springframework.http.client.ClientHttpRequest request, String state, String scope)
            throws java.io.IOException {
        return withSuccess(
                        """
                        {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"%s","state":"%s"}
                        """
                                .formatted(scope, state),
                        MediaType.APPLICATION_JSON)
                .createResponse(request);
    }

    private static String form(String body, String name) {
        return field(body, name);
    }

    private static String query(String uri, String name) {
        int q = uri.indexOf('?');
        return field(q < 0 ? "" : uri.substring(q + 1), name);
    }

    private static String field(String encoded, String name) {
        if (encoded == null) {
            return null;
        }
        for (String part : encoded.split("&")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8);
            if (name.equals(key)) {
                return URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
