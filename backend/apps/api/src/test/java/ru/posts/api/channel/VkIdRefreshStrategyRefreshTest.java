package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkChannelConnectProperties;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

@ExtendWith(MockitoExtension.class)
class VkIdRefreshStrategyRefreshTest {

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
        crypto = TokenCryptoService.fromKeyMaterial("vk-strategy-test");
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
        properties.setVkRedirectUri("https://fallback.example/cb");
        properties.setVkScopes("groups wall photos video docs");

        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();

        account = new SocialAccountEntity();
        account.setId(accountId);
        account.setWorkspaceId(workspaceId);
        account.setNetwork("vk");
        account.setDeviceId("device-SECRET");
        account.setOauthRedirectUri(REDIRECT);
        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        account.setRefreshTokenEnc(crypto.seal(dek, "refresh-SECRET"));
        account.setAccessTokenEnc(crypto.seal(dek, "access-SECRET"));
        account.setScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        account.setRequestedScopes(new String[] {"groups", "wall", "photos", "video", "docs"});
        account.setScopesConfirmed(true);
        account.setTokenVersion(1);
        lenient().when(socialAccountRepository.findByIdForUpdate(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.findById(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void legacyRefreshSendsScopeInTheBody() {
        properties.setVkRefreshStrategy("LEGACY");
        AtomicReference<String> body = new AtomicReference<>();
        expectForm(TOKEN_URI, body, true);

        refresher().ensureFresh(accountId);

        assertThat(body.get()).contains("scope=");
        assertThat(form(body.get(), "scope")).contains("wall");
        server.verify();
    }

    @Test
    void noScopeRefreshOmitsScopeFromTheBody() {
        properties.setVkRefreshStrategy("NO_SCOPE");
        AtomicReference<String> body = new AtomicReference<>();
        expectForm(TOKEN_URI, body, false);

        refresher().ensureFresh(accountId);

        assertThat(body.get()).doesNotContain("scope=");
        assertThat(form(body.get(), "refresh_token")).isEqualTo("refresh-SECRET");
        server.verify();
    }

    @Test
    void sdkCompatibleRefreshUsesQueryParamsEncodedRedirectAndBodyRefreshToken() {
        properties.setVkRefreshStrategy("SDK_COMPATIBLE");
        AtomicReference<String> uri = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        server.expect(request -> {
                    uri.set(request.getURI().toString());
                    body.set(request.getBody().toString());
                    assertThat(request.getURI().toString()).startsWith(TOKEN_URI + "?");
                })
                .andRespond(request -> success(request, query(request.getURI().toString(), "state")));

        refresher().ensureFresh(accountId);

        assertThat(uri.get()).contains("grant_type=refresh_token");
        assertThat(uri.get()).contains("client_id=54917886");
        assertThat(uri.get()).contains("device_id=device-SECRET");
        assertThat(uri.get()).contains("redirect_uri=" + URLEncoder.encode(REDIRECT, StandardCharsets.UTF_8));
        assertThat(uri.get()).contains("state=");
        assertThat(uri.get()).contains("scope=");
        assertThat(query(uri.get(), "scope")).contains("wall");
        assertThat(query(uri.get(), "scope")).contains("groups");
        assertThat(body.get()).isEqualTo("refresh_token=refresh-SECRET");
        assertThat(query(uri.get(), "redirect_uri")).isEqualTo(REDIRECT);
        server.verify();
    }

    @Test
    void sdkCompatibleRefreshKeepsWallAndGroupsWhenVkReturnsPersonalInfo() {
        properties.setVkRefreshStrategy("SDK_COMPATIBLE");
        AtomicReference<String> uri = new AtomicReference<>();
        server.expect(request -> uri.set(request.getURI().toString())).andRespond(request -> withSuccess(
                        """
                                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"vkid.personal_info","state":"%s"}
                                """
                                .formatted(query(request.getURI().toString(), "state")),
                        MediaType.APPLICATION_JSON)
                .createResponse(request));

        SocialAccountEntity fresh = refresher().ensureFresh(accountId);

        assertThat(query(uri.get(), "scope")).contains("wall");
        assertThat(query(uri.get(), "scope")).contains("groups");
        assertThat(fresh.getScopes()).containsExactly("vkid.personal_info");
        assertThat(fresh.getLostScopes()).contains("wall", "groups");
        assertThat(fresh.isScopesConfirmed()).isTrue();
        assertThat(fresh.isPublishingPaused()).isTrue();
        assertThat(fresh.getConnectionState()).isEqualTo("TEMPORARILY_BLOCKED");
        assertThat(fresh.getConnectionReason()).isEqualTo("refresh_scope_narrowed_retrying");
        assertThat(fresh.getRefreshRetryCount()).isEqualTo(1);
        assertThat(fresh.getRefreshRetryAfter()).isNotNull();
        server.verify();
    }

    @Test
    void defaultStrategySendsWallAndGroupsOnRefresh() {
        properties.setVkRefreshStrategy(null);
        AtomicReference<String> body = new AtomicReference<>();
        expectForm(TOKEN_URI, body, true);

        refresher().ensureFresh(accountId);

        assertThat(form(body.get(), "scope")).contains("wall");
        assertThat(form(body.get(), "scope")).contains("groups");
        server.verify();
    }

    @Test
    void sdkCompatibleFallsBackToConfiguredRedirectUri() {
        properties.setVkRefreshStrategy("SDK_COMPATIBLE");
        account.setOauthRedirectUri(null);
        AtomicReference<String> uri = new AtomicReference<>();
        server.expect(request -> uri.set(request.getURI().toString()))
                .andRespond(request -> success(request, query(request.getURI().toString(), "state")));

        refresher().ensureFresh(accountId);

        assertThat(query(uri.get(), "redirect_uri")).isEqualTo("https://fallback.example/cb");
        server.verify();
    }

    @Test
    void vk22_twentyFourSequentialRefreshesKeepPublishingScopes() {
        properties.setVkRefreshStrategy("NO_SCOPE");
        AtomicInteger calls = new AtomicInteger();
        server.expect(org.springframework.test.web.client.ExpectedCount.times(24), requestTo(TOKEN_URI))
                .andRespond(request -> {
                    int n = calls.incrementAndGet();
                    String state = form(request.getBody().toString(), "state");
                    account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
                    return withSuccess(
                                    """
                                    {"access_token":"at-%d","refresh_token":"rt-%d","expires_in":3600,"scope":"groups wall photos video docs","state":"%s"}
                                    """
                                            .formatted(n, n, state),
                                    MediaType.APPLICATION_JSON)
                            .createResponse(request);
                });

        VkIdUserTokenRefresher refresher = refresher();
        for (int i = 0; i < 24; i++) {
            account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
            SocialAccountEntity fresh = refresher.ensureFresh(accountId);
            assertThat(fresh.getScopes()).contains("wall", "photos", "video", "docs");
            assertThat(crypto.unseal(dek, fresh.getRefreshTokenEnc())).isEqualTo("rt-" + (i + 1));
        }

        assertThat(calls).hasValue(24);
        assertThat(account.getTokenVersion()).isEqualTo(25);
        server.verify();
    }

    @Test
    void vk24_strategyRollbackKeepsTokensAndScopes() {
        properties.setVkRefreshStrategy("LEGACY");
        AtomicReference<String> firstBody = new AtomicReference<>();
        expectForm(TOKEN_URI, firstBody, true);
        VkIdUserTokenRefresher first = refresher();
        first.ensureFresh(accountId);
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("new-rt");
        String[] scopesAfterLegacy = account.getScopes().clone();

        properties.setVkRefreshStrategy("SDK_COMPATIBLE");
        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        server.reset();
        server.expect(request -> assertThat(request.getURI().getQuery()).contains("grant_type=refresh_token"))
                .andRespond(request -> success(request, query(request.getURI().toString(), "state")));
        refresher().ensureFresh(accountId);
        assertThat(account.getScopes()).containsExactly(scopesAfterLegacy);
        assertThat(account.getOauthRedirectUri()).isEqualTo(REDIRECT);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("new-at");

        properties.setVkRefreshStrategy("LEGACY");
        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        server.reset();
        AtomicReference<String> rolledBack = new AtomicReference<>();
        expectForm(TOKEN_URI, rolledBack, true);
        refresher().ensureFresh(accountId);

        assertThat(rolledBack.get()).contains("scope=");
        assertThat(account.getScopes()).contains("wall");
        assertThat(account.getRequestedScopes()).contains("photos", "video", "docs");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("new-rt");
        server.verify();
    }

    @Test
    void refreshLogsNameTheStrategyAndOmitSecrets() {
        properties.setVkRefreshStrategy("NO_SCOPE");
        Logger logger = (Logger) LoggerFactory.getLogger(VkIdUserTokenRefresher.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            AtomicReference<String> body = new AtomicReference<>();
            expectForm(TOKEN_URI, body, false);
            refresher().ensureFresh(accountId);
            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertThat(logs).contains("vk.token.refresh.started");
            assertThat(logs).contains("strategy=NO_SCOPE");
            assertThat(logs).contains("vk.token.refresh.succeeded");
            assertThat(logs).doesNotContain("refresh-SECRET");
            assertThat(logs).doesNotContain("access-SECRET");
            assertThat(logs).doesNotContain("new-at");
            assertThat(logs).doesNotContain("new-rt");
            assertThat(logs).doesNotContain("device-SECRET");
            String state = form(body.get(), "state");
            if (state != null) {
                assertThat(logs).doesNotContain(state);
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void successfulRefreshDoesNotTryASecondStrategy() {
        properties.setVkRefreshStrategy("LEGACY");
        AtomicInteger calls = new AtomicInteger();
        server.expect(requestTo(TOKEN_URI)).andRespond(request -> {
            calls.incrementAndGet();
            return success(request, form(request.getBody().toString(), "state"));
        });

        refresher().ensureFresh(accountId);

        assertThat(calls).hasValue(1);
        server.verify();
    }

    private VkIdUserTokenRefresher refresher() {
        return new VkIdUserTokenRefresher(properties, socialAccountRepository, keys, crypto, builder.build());
    }

    private void expectForm(String uri, AtomicReference<String> body, boolean expectScope) {
        server.expect(requestTo(uri))
                .andExpect(request -> {
                    body.set(request.getBody().toString());
                    if (expectScope) {
                        assertThat(body.get()).contains("scope=");
                    } else {
                        assertThat(body.get()).doesNotContain("scope=");
                    }
                })
                .andRespond(request -> success(request, form(request.getBody().toString(), "state")));
    }

    private org.springframework.http.client.ClientHttpResponse success(
            org.springframework.http.client.ClientHttpRequest request, String state) throws java.io.IOException {
        return withSuccess(
                        """
                        {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"groups wall photos video docs","state":"%s"}
                        """
                                .formatted(state),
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
