package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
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
class VkSocialAccountTokenRefreshServiceTest {

    private static final String TOKEN_URI = "https://id.vk.ru/oauth2/auth";

    @Mock
    private SocialAccountRepository socialAccountRepository;

    @Mock
    private WorkspaceDataKeyRepository keys;

    private TokenCryptoService crypto;
    private byte[] dek;
    private ReentrantLock rowLock;
    private VkIdUserTokenRefresher refresher;
    private MockRestServiceServer server;
    private UUID accountId;
    private UUID workspaceId;
    private SocialAccountEntity account;

    @BeforeEach
    void setUp() {
        crypto = TokenCryptoService.fromKeyMaterial("vk-refresh-test");
        dek = crypto.generateDek();
        workspaceId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        WorkspaceDataKeyEntity key = new WorkspaceDataKeyEntity();
        key.setWorkspaceId(workspaceId);
        key.setDekEnc(crypto.wrapDek(dek));
        when(keys.findById(workspaceId)).thenReturn(Optional.of(key));

        VkChannelConnectProperties properties = new VkChannelConnectProperties();
        properties.setVkTokenUri(TOKEN_URI);
        properties.setVkAuthorizationUri("https://id.vk.ru/authorize");
        properties.setVkClientId("54917886");

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        refresher = new VkIdUserTokenRefresher(properties, socialAccountRepository, keys, crypto, builder.build());

        account = new SocialAccountEntity();
        account.setId(accountId);
        account.setWorkspaceId(workspaceId);
        account.setNetwork("vk");
        account.setDeviceId("device-9");
        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        account.setRefreshTokenEnc(crypto.seal(dek, "old-rt"));
        account.setAccessTokenEnc(crypto.seal(dek, "old-at"));
        account.setScopes(new String[] {"wall", "groups", "vkid.personal_info"});
        account.setScopesConfirmed(true);
        account.setTokenVersion(3);
        lenient().when(socialAccountRepository.findByIdForUpdate(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void refreshSendsStateAndRotatesTokensOnce() {
        server.expect(requestTo(TOKEN_URI))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    assertThat(body).contains("grant_type=refresh_token");
                    assertThat(body).contains("device_id=device-9");
                    assertThat(body).contains("client_id=54917886");
                    assertThat(body).contains("state=");
                    assertThat(body).doesNotContain("client_secret");
                })
                .andRespond(request -> {
                    String sent = request.getBody().toString();
                    String state = sent.replaceAll(".*state=([^&]+).*", "$1");
                    return withSuccess(
                                    """
                                    {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"state":"%s"}
                                    """
                                            .formatted(state),
                                    MediaType.APPLICATION_JSON)
                            .createResponse(request);
                });

        VkSocialAccountTokenRefreshService service = new VkSocialAccountTokenRefreshService(refresher);
        SocialAccountEntity fresh = service.ensureFresh(account);
        service.ensureFresh(fresh);

        server.verify();
        verify(socialAccountRepository, times(1)).save(any());
        assertThat(fresh.getTokenExpiresAt()).isAfter(Instant.now().plus(30, ChronoUnit.MINUTES));
    }

    @Test
    void echoedStateMismatchIsRejected() {
        server.expect(requestTo(TOKEN_URI))
                .andRespond(withSuccess(
                        "{\"access_token\":\"new-at\",\"refresh_token\":\"new-rt\",\"expires_in\":3600,\"state\":\"other\"}",
                        MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> refresher.ensureFresh(accountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("state mismatch");
        verify(socialAccountRepository, times(0)).save(any());
    }

    @Test
    void omittedScopeKeepsLastKnownScopesAsUnconfirmed() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"state":"%s"}
                """);

        SocialAccountEntity fresh = refresher.ensureFresh(accountId);

        assertThat(fresh.getScopes()).containsExactly("wall", "groups", "vkid.personal_info");
        assertThat(fresh.isScopesConfirmed()).isFalse();
        assertThat(fresh.getTokenVersion()).isEqualTo(4);
        assertThat(crypto.unseal(dek, fresh.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(crypto.unseal(dek, fresh.getRefreshTokenEnc())).isEqualTo("new-rt");
        assertThat(fresh.getId()).isEqualTo(accountId);
    }

    @Test
    void explicitScopeChangeReplacesStoredScopes() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                """);

        SocialAccountEntity fresh = refresher.ensureFresh(accountId);

        assertThat(fresh.getScopes()).containsExactly("wall", "groups");
        assertThat(fresh.isScopesConfirmed()).isTrue();
        assertThat(fresh.getTokenVersion()).isEqualTo(4);
    }

    @Test
    void refreshFormSendsConfirmedScopesThatIncludeWall() {
        assertThat(captureRefreshScope()).isEqualTo("wall groups vkid.personal_info");
    }

    @Test
    void refreshFormSendsConfiguredScopesWhenOnlyPersonalInfoIsStored() {
        account.setScopes(new String[] {"vkid.personal_info"});
        account.setScopesConfirmed(true);
        account.setRequestedScopes(new String[0]);

        assertThat(captureRefreshScope()).isEqualTo("groups wall");
    }

    @Test
    void refreshFormUnitesUnconfirmedScopesWithRequestedScopes() {
        account.setScopes(new String[] {"vkid.personal_info"});
        account.setScopesConfirmed(false);
        account.setRequestedScopes(new String[] {"groups", "wall"});

        assertThat(captureRefreshScope()).isEqualTo("groups wall vkid.personal_info");
    }

    @Test
    void explicitPersonalInfoScopeReplacesStoredScopes() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"vkid.personal_info","state":"%s"}
                """);

        SocialAccountEntity fresh = refresher.ensureFresh(accountId);

        assertThat(fresh.getScopes()).containsExactly("vkid.personal_info");
        assertThat(fresh.isScopesConfirmed()).isTrue();
        assertThat(fresh.getTokenVersion()).isEqualTo(4);
    }

    @Test
    void invalidScopeRetriesOnceWithoutScope() {
        Logger logger = (Logger) LoggerFactory.getLogger(VkIdUserTokenRefresher.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            server.expect(requestTo(TOKEN_URI))
                    .andExpect(
                            request -> assertThat(request.getBody().toString()).contains("scope="))
                    .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("{\"error\":\"invalid_scope\",\"error_description\":\"old-rt vk2.a.LEAKEDACCESS\"}"));
            server.expect(requestTo(TOKEN_URI))
                    .andExpect(
                            request -> assertThat(request.getBody().toString()).doesNotContain("scope="))
                    .andRespond(request -> {
                        String state = formField(request.getBody().toString(), "state");
                        return withSuccess(
                                        """
                                        {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall","state":"%s"}
                                        """
                                                .formatted(state),
                                        MediaType.APPLICATION_JSON)
                                .createResponse(request);
                    });

            SocialAccountEntity fresh = refresher.ensureFresh(accountId);

            server.verify();
            assertThat(fresh.getScopes()).containsExactly("wall");
            assertThat(fresh.isScopesConfirmed()).isTrue();
            String logs = logsOf(appender);
            assertThat(logs).contains("invalid_scope");
            assertThat(logs).contains(accountId.toString());
            assertThat(logs).doesNotContain("old-rt");
            assertThat(logs).doesNotContain("vk2.a.LEAKEDACCESS");
            assertThat(logs).doesNotContain("new-at");
            assertThat(logs).doesNotContain("new-rt");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void invalidScopeInJsonBodyRetriesOnceWithoutScope() {
        server.expect(requestTo(TOKEN_URI))
                .andRespond(withSuccess("{\"error\":\"invalid_scope\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TOKEN_URI))
                .andExpect(request -> assertThat(request.getBody().toString()).doesNotContain("scope="))
                .andRespond(request -> {
                    String state = formField(request.getBody().toString(), "state");
                    return withSuccess(
                                    """
                                    {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"state":"%s"}
                                    """
                                            .formatted(state),
                                    MediaType.APPLICATION_JSON)
                            .createResponse(request);
                });

        SocialAccountEntity fresh = refresher.ensureFresh(accountId);

        server.verify();
        assertThat(fresh.isScopesConfirmed()).isFalse();
        assertThat(fresh.getTokenVersion()).isEqualTo(4);
    }

    @Test
    void otherRefreshErrorDoesNotRetry() {
        server.expect(requestTo(TOKEN_URI))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"invalid_grant\"}"));

        assertThatThrownBy(() -> refresher.ensureFresh(accountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OAuth token exchange rejected for vk");
        server.verify();
        assertThat(account.getTokenVersion()).isEqualTo(3);

        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        server.reset();
        server.expect(requestTo(TOKEN_URI))
                .andRespond(withSuccess("{\"error\":\"server_error\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> refresher.ensureFresh(accountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OAuth token exchange failed for vk");
        server.verify();
        assertThat(account.getTokenVersion()).isEqualTo(3);
    }

    @Test
    void refreshLogNamesScopesAndOmitsTokens() {
        Logger logger = (Logger) LoggerFactory.getLogger(VkIdUserTokenRefresher.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            respondWith(
                    """
                    {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                    """);
            refresher.ensureFresh(accountId);
            String logs = logsOf(appender);
            assertThat(logs).contains("VK ID refresh: socialAccountId=" + accountId);
            assertThat(logs).contains("requestedScope=wall groups vkid.personal_info");
            assertThat(logs).contains("returnedScope=wall groups");
            assertThat(logs).contains("scopesConfirmed=true");
            assertThat(logs).doesNotContain("old-rt");
            assertThat(logs).doesNotContain("old-at");
            assertThat(logs).doesNotContain("new-at");
            assertThat(logs).doesNotContain("new-rt");
            assertThat(logs).doesNotContain("device-9");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void http200And403WithBodyAnd403WithoutBodyStayDistinct() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall","state":"%s"}
                """);
        SocialAccountEntity fresh = refresher.ensureFresh(accountId);
        assertThat(crypto.unseal(dek, fresh.getAccessTokenEnc())).isEqualTo("new-at");

        fresh.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        server.reset();
        server.expect(requestTo(TOKEN_URI))
                .andRespond(
                        withStatus(HttpStatus.FORBIDDEN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        "{\"error\":\"invalid_grant\",\"error_description\":\"LEAKED_REFRESH_PLAIN vk2.a.LEAKEDACCESS\"}"));

        assertThatThrownBy(() -> refresher.ensureFresh(accountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OAuth token exchange rejected for vk")
                .hasMessageNotContaining("LEAKED_REFRESH_PLAIN")
                .hasMessageNotContaining("vk2.a.LEAKEDACCESS")
                .hasMessageNotContaining("vk-refresh-test")
                .hasMessageNotContaining("old-rt")
                .hasMessageNotContaining("new-at");
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.getScopes()).containsExactly("wall");

        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        server.reset();
        server.expect(requestTo(TOKEN_URI)).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> refresher.ensureFresh(accountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OAuth token exchange failed for vk without a provider error");
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("new-at");
    }

    @Test
    void refreshErrorsDoNotLogTokensOrKek() {
        Logger logger = (Logger) LoggerFactory.getLogger(VkIdUserTokenRefresher.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            server.expect(requestTo(TOKEN_URI))
                    .andRespond(withStatus(HttpStatus.FORBIDDEN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("{\"error\":\"invalid_grant\",\"error_description\":\"LEAKED_REFRESH_PLAIN\","
                                    + "\"access_token\":\"vk2.a.LEAKEDACCESS\",\"refresh_token\":\"old-rt\","
                                    + "\"kek\":\"vk-refresh-test\"}"));

            assertThatThrownBy(() -> refresher.ensureFresh(accountId)).isInstanceOf(IllegalStateException.class);

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(logs).doesNotContain("LEAKED_REFRESH_PLAIN");
            assertThat(logs).doesNotContain("vk2.a.LEAKEDACCESS");
            assertThat(logs).doesNotContain("old-rt");
            assertThat(logs).doesNotContain("old-at");
            assertThat(logs).doesNotContain("vk-refresh-test");
            assertThat(logs).contains("rejected");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void concurrentRefreshKeepsOneNewTokenPair() throws Exception {
        AtomicInteger http = new AtomicInteger();
        rowLock = new ReentrantLock(true);
        CountDownLatch firstRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        when(socialAccountRepository.findByIdForUpdate(accountId)).thenAnswer(invocation -> {
            rowLock.lock();
            return Optional.of(account);
        });
        when(socialAccountRepository.save(any())).thenAnswer(invocation -> {
            SocialAccountEntity saved = invocation.getArgument(0);
            account.setAccessTokenEnc(saved.getAccessTokenEnc());
            account.setRefreshTokenEnc(saved.getRefreshTokenEnc());
            account.setTokenExpiresAt(saved.getTokenExpiresAt());
            account.setTokenVersion(saved.getTokenVersion());
            account.setScopes(saved.getScopes());
            account.setScopesConfirmed(saved.isScopesConfirmed());
            return account;
        });
        server.expect(requestTo(TOKEN_URI)).andRespond(request -> {
            http.incrementAndGet();
            firstRequestStarted.countDown();
            try {
                if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("refresh was not released");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("refresh wait interrupted", ex);
            }
            String sent = request.getBody().toString();
            String state = sent.replaceAll(".*state=([^&]+).*", "$1");
            return withSuccess(
                            """
                            {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                            """
                                    .formatted(state),
                            MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(this::refreshAndUnlock);
            assertThat(firstRequestStarted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> second = pool.submit(this::refreshAndUnlock);
            releaseFirst.countDown();
            first.get(8, TimeUnit.SECONDS);
            second.get(8, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            if (rowLock.isHeldByCurrentThread()) {
                rowLock.unlock();
            }
        }

        assertThat(http).hasValue(1);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("new-rt");
        assertThat(account.getTokenVersion()).isEqualTo(4);
        assertThat(account.getScopes()).containsExactly("wall", "groups");
        server.verify();
    }

    private void refreshAndUnlock() {
        try {
            refresher.ensureFresh(accountId);
        } finally {
            if (rowLock != null && rowLock.isHeldByCurrentThread()) {
                rowLock.unlock();
            }
        }
    }

    private String captureRefreshScope() {
        AtomicReference<String> body = new AtomicReference<>();
        server.expect(requestTo(TOKEN_URI))
                .andExpect(request -> body.set(request.getBody().toString()))
                .andRespond(request -> {
                    String state = formField(request.getBody().toString(), "state");
                    return withSuccess(
                                    """
                                    {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"state":"%s"}
                                    """
                                            .formatted(state),
                                    MediaType.APPLICATION_JSON)
                            .createResponse(request);
                });
        refresher.ensureFresh(accountId);
        return formField(body.get(), "scope");
    }

    private static String logsOf(ListAppender<ILoggingEvent> appender) {
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
    }

    private static String formField(String body, String name) {
        if (body == null) {
            return null;
        }
        for (String part : body.split("&")) {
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

    private void respondWith(String template) {
        server.expect(requestTo(TOKEN_URI)).andRespond(request -> {
            String sent = request.getBody().toString();
            String state = sent.replaceAll(".*state=([^&]+).*", "$1");
            return withSuccess(template.formatted(state), MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
    }
}
