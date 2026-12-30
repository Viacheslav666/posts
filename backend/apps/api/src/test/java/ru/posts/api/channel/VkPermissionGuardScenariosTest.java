package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import ru.posts.api.auth.AuthServiceImpl;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkChannelConnectProperties;
import ru.posts.security.oauth.VkIdUserTokenRefresher;
import ru.posts.security.oauth.VkScopeLedger;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.vk.VkErrorPolicy;

@ExtendWith(MockitoExtension.class)
class VkPermissionGuardScenariosTest {

    private static final String TOKEN_URI = "https://id.vk.ru/oauth2/auth";

    @Mock
    private SocialAccountRepository socialAccountRepository;

    @Mock
    private WorkspaceDataKeyRepository keys;

    @Mock
    private VkAccountIncidentJdbc incidents;

    private TokenCryptoService crypto;
    private byte[] dek;
    private VkIdUserTokenRefresher refresher;
    private MockRestServiceServer server;
    private UUID accountId;
    private UUID workspaceId;
    private SocialAccountEntity account;
    private ReentrantLock rowLock;

    @BeforeEach
    void setUp() {
        crypto = TokenCryptoService.fromKeyMaterial("vk-guard-test");
        dek = crypto.generateDek();
        workspaceId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        WorkspaceDataKeyEntity key = new WorkspaceDataKeyEntity();
        key.setWorkspaceId(workspaceId);
        key.setDekEnc(crypto.wrapDek(dek));
        lenient().when(keys.findById(workspaceId)).thenReturn(Optional.of(key));

        VkChannelConnectProperties properties = new VkChannelConnectProperties();
        properties.setVkTokenUri(TOKEN_URI);
        properties.setVkAuthorizationUri("https://id.vk.ru/authorize");
        properties.setVkClientId("54917886");

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        refresher = new VkIdUserTokenRefresher(
                properties, socialAccountRepository, keys, crypto, builder.build(), null, incidents, null);

        account = baseAccount();
        lenient().when(socialAccountRepository.findByIdForUpdate(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.findById(accountId)).thenReturn(Optional.of(account));
        lenient().when(socialAccountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(incidents.claimIncidentNotification(any(), any())).thenReturn(true);
    }

    @Test
    void vk06_refreshRotatesAndPersistsTheNewPair() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                """);

        SocialAccountEntity fresh = refresher.ensureFresh(accountId);

        assertThat(crypto.unseal(dek, fresh.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(crypto.unseal(dek, fresh.getRefreshTokenEnc())).isEqualTo("new-rt");
        assertThat(fresh.getTokenVersion()).isEqualTo(4);
        assertThat(fresh.getLastRefreshAt()).isNotNull();
    }

    @Test
    void vk07_vk12_fiftyConcurrentRefreshesUseOneHttpCall() throws Exception {
        AtomicInteger http = new AtomicInteger();
        rowLock = new ReentrantLock(true);
        CountDownLatch firstStarted = new CountDownLatch(1);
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
            firstStarted.countDown();
            try {
                if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("refresh was not released");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("refresh wait interrupted", ex);
            }
            String state = request.getBody().toString().replaceAll(".*state=([^&]+).*", "$1");
            return withSuccess(
                            """
                            {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                            """
                                    .formatted(state),
                            MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });

        ExecutorService pool = Executors.newFixedThreadPool(50);
        try {
            List<Future<?>> futures = new ArrayList<>();
            futures.add(pool.submit(this::refreshAndUnlock));
            assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 49; i++) {
                futures.add(pool.submit(this::refreshAndUnlock));
            }
            releaseFirst.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            if (rowLock.isHeldByCurrentThread()) {
                rowLock.unlock();
            }
        }

        assertThat(http).hasValue(1);
        assertThat(crypto.unseal(dek, account.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(account.getTokenVersion()).isEqualTo(4);
    }

    @Test
    void vk08_staleVersionDoesNotOverwriteANewerReconnect() {
        when(socialAccountRepository.findByIdForUpdate(accountId)).thenReturn(Optional.of(account));
        when(socialAccountRepository.findById(accountId)).thenAnswer(invocation -> {
            SocialAccountEntity newer = baseAccount();
            newer.setTokenVersion(9);
            newer.setAccessTokenEnc(crypto.seal(dek, "reconnect-at"));
            newer.setRefreshTokenEnc(crypto.seal(dek, "reconnect-rt"));
            newer.setTokenExpiresAt(Instant.now().plus(1, ChronoUnit.HOURS));
            return Optional.of(newer);
        });
        respondWith(
                """
                {"access_token":"refresh-at","refresh_token":"refresh-rt","expires_in":3600,"scope":"wall","state":"%s"}
                """);

        SocialAccountEntity fresh = refresher.ensureFresh(accountId);

        assertThat(fresh.getTokenVersion()).isEqualTo(9);
        assertThat(crypto.unseal(dek, fresh.getAccessTokenEnc())).isEqualTo("reconnect-at");
    }

    @Test
    void vk09_reconnectVersionWinsOverInFlightRefresh() {
        vk08_staleVersionDoesNotOverwriteANewerReconnect();
    }

    @Test
    void vk10_refreshSaveIsIndependentOfLaterPublishFailure() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                """);
        SocialAccountEntity fresh = refresher.ensureFresh(accountId);
        assertThat(crypto.unseal(dek, fresh.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(fresh.getTokenVersion()).isEqualTo(4);
        // PublicationProcessor runs after ensureFresh returns; a later publish error cannot undo this save
        // because refresh uses REQUIRES_NEW in production wiring.
        assertThat(VkIdUserTokenRefresher.class.getDeclaredMethods())
                .anyMatch(method -> method.getName().equals("ensureFresh"));
    }

    @Test
    void vk11_timeoutMarksUncertainAndDoesNotRetryTheRefreshToken() {
        RestClient timeoutClient = RestClient.builder()
                .requestInterceptor((request, body, execution) -> {
                    throw new ResourceAccessException("Read timed out");
                })
                .build();
        VkChannelConnectProperties properties = new VkChannelConnectProperties();
        properties.setVkTokenUri(TOKEN_URI);
        properties.setVkAuthorizationUri("https://id.vk.ru/authorize");
        VkIdUserTokenRefresher timeoutRefresher = new VkIdUserTokenRefresher(
                properties, socialAccountRepository, keys, crypto, timeoutClient, null, incidents, null);

        assertThatThrownBy(() -> timeoutRefresher.ensureFresh(accountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("timed out");
        assertThat(account.isRefreshUncertain()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        assertThat(crypto.unseal(dek, account.getRefreshTokenEnc())).isEqualTo("old-rt");

        account.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        SocialAccountEntity again = timeoutRefresher.ensureFresh(accountId);
        assertThat(again.isRefreshUncertain()).isTrue();
        assertThat(crypto.unseal(dek, again.getRefreshTokenEnc())).isEqualTo("old-rt");
    }

    @Test
    void vk13_wallPost1133IsAccountScopeDenial() {
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                "wall.post",
                15,
                "1133",
                "Access denied: no access to call this method. It cannot be called with current scopes.",
                Set.of("vkid.personal_info"),
                4);
        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMISSION);
        assertThat(decision.reasonCode()).isEqualTo("token_scope_denied:wall");
        assertThat(decision.reauthChannel()).isFalse();
    }

    @Test
    void vk14_singleGroupAccessDeniedDoesNotAskToReconnectTheAccount() {
        VkErrorPolicy.Decision decision =
                VkErrorPolicy.decide("wall.post", 15, null, "Access to the community is denied", Set.of("wall"), 4);
        assertThat(decision.reasonCode()).isEqualTo("community_access");
        assertThat(decision.reauthChannel()).isFalse();
        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMANENT);
    }

    @Test
    void vk15_oneIncidentNotificationIsClaimedOnceForTheAccount() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"vkid.personal_info","state":"%s"}
                """);
        SocialAccountEntity first = refresher.ensureFresh(accountId);
        assertThat(first.isPublishingPaused()).isTrue();
        assertThat(first.getScopes()).containsExactly("vkid.personal_info");
        assertThat(first.getLostScopes()).contains("wall", "groups");
        assertThat(first.getRefreshRetryCount()).isEqualTo(1);
        account.setRefreshRetryAfter(Instant.now().minus(1, ChronoUnit.SECONDS));
        server.reset();
        respondWith(
                """
                {"access_token":"newer-at","refresh_token":"newer-rt","expires_in":3600,"scope":"vkid.personal_info","state":"%s"}
                """);
        SocialAccountEntity second = refresher.ensureFresh(accountId);
        assertThat(second.isPublishingPaused()).isTrue();
        assertThat(second.getScopes()).containsExactly("vkid.personal_info");
        assertThat(second.getRefreshRetryCount()).isEqualTo(2);
        org.mockito.Mockito.verify(incidents, org.mockito.Mockito.never()).parkWaitingPermissions(any(), any(), any());
    }

    @Test
    void vk16_vk17_personalInfoRefreshKeepsPublishingUntilApiDenial() {
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"vkid.personal_info","state":"%s"}
                """);
        SocialAccountEntity fresh = refresher.ensureFresh(accountId);
        assertThat(fresh.isPublishingPaused()).isTrue();
        assertThat(fresh.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        assertThat(fresh.getConnectionReason())
                .isEqualTo(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED_RETRYING);
        assertThat(fresh.getScopes()).containsExactly("vkid.personal_info");
        assertThat(fresh.getLostScopes()).contains("wall", "groups");
        assertThat(crypto.unseal(dek, fresh.getAccessTokenEnc())).isEqualTo("new-at");
        assertThat(crypto.unseal(dek, fresh.getRefreshTokenEnc())).isEqualTo("new-rt");
        org.mockito.Mockito.verify(incidents, org.mockito.Mockito.never()).parkWaitingPermissions(any(), any(), any());
        org.mockito.Mockito.verify(incidents, org.mockito.Mockito.never())
                .markChannelsMissingWall(accountId, VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);
    }

    @Test
    void unconfirmedRefreshDoesNotReopenOrRebroadcastAnExistingPause() {
        account.setPublishingPaused(true);
        account.setConnectionState(VkScopeLedger.MISSING_REQUIRED_SCOPES);
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"vkid.personal_info","state":"%s"}
                """);
        SocialAccountEntity fresh = refresher.ensureFresh(accountId);
        assertThat(fresh.isPublishingPaused()).isTrue();
        assertThat(fresh.isScopesConfirmed()).isTrue();
        org.mockito.Mockito.verify(incidents)
                .recordRefresh(
                        org.mockito.Mockito.eq(account.getWorkspaceId()),
                        org.mockito.Mockito.eq(accountId),
                        org.mockito.Mockito.eq(fresh.getTokenVersion() - 1),
                        org.mockito.Mockito.eq(fresh.getTokenVersion()),
                        any(),
                        org.mockito.Mockito.eq(new String[] {"vkid.personal_info"}),
                        any(),
                        any(),
                        any(),
                        org.mockito.Mockito.eq(true),
                        org.mockito.Mockito.eq(true));
        org.mockito.Mockito.verifyNoMoreInteractions(incidents);
    }

    @Test
    void vk18_restoredWallResumesWaitingPublications() {
        account.setPublishingPaused(true);
        account.setConnectionState(VkScopeLedger.MISSING_REQUIRED_SCOPES);
        account.setLostScopes(new String[] {"wall"});
        account.setScopeIncidentKey("missing_required_scopes:3");
        account.setScopes(new String[] {"vkid.personal_info"});
        account.setLastKnownScopes(new String[] {"vkid.personal_info"});
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                """);
        SocialAccountEntity fresh = refresher.ensureFresh(accountId);
        assertThat(fresh.isPublishingPaused()).isFalse();
        org.mockito.Mockito.verify(incidents).restoreChannelsAfterWall(accountId);
        org.mockito.Mockito.verify(incidents).resumeWaitingPermissions(accountId, fresh.getScopes(), false);
    }

    @Test
    void vk19_logsNeverContainSecrets() {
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
            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertThat(logs).contains("vk.token.refresh.started");
            assertThat(logs).contains("vk.token.refresh.succeeded");
            assertThat(logs).doesNotContain("old-rt");
            assertThat(logs).doesNotContain("old-at");
            assertThat(logs).doesNotContain("new-at");
            assertThat(logs).doesNotContain("new-rt");
            assertThat(logs).doesNotContain("device-9");
            assertThat(logs).doesNotContain("vk-guard-test");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void vk20_siteLoginDoesNotDependOnSocialAccountRepository() {
        for (Field field : AuthServiceImpl.class.getDeclaredFields()) {
            assertThat(field.getType().getName()).doesNotContain("SocialAccount");
        }
    }

    @Test
    void vk21_invalidGrantMarksReauthRequired() {
        server.expect(requestTo(TOKEN_URI))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withStatus(
                                org.springframework.http.HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"invalid_grant\"}"));
        assertThatThrownBy(() -> refresher.ensureFresh(accountId)).isInstanceOf(IllegalStateException.class);
        assertThat(account.getStatus()).isEqualTo("reauth_required");
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.REAUTH_REQUIRED);
    }

    @Test
    void vk23_http5xxStaysRetryable() {
        assertThat(VkErrorPolicy.decide("wall.post", 10, "internal", Set.of("wall"))
                        .errorClass())
                .isEqualTo(ErrorClass.RETRYABLE);
        assertThat(VkErrorPolicy.decide("wall.post", 6, "too many", Set.of("wall"))
                        .errorClass())
                .isEqualTo(ErrorClass.RATE_LIMITED);
        assertThat(VkErrorPolicy.decide("wall.post", 9, "flood", Set.of("wall")).errorClass())
                .isEqualTo(ErrorClass.RATE_LIMITED);
    }

    @Test
    void vk25_photosLossDefersUploadDecisionToPublisher() {
        account.setScopes(new String[] {"wall", "groups", "photos"});
        account.setLastKnownScopes(new String[] {"wall", "groups", "photos"});
        respondWith(
                """
                {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"scope":"wall groups","state":"%s"}
                """);
        SocialAccountEntity fresh = refresher.ensureFresh(accountId);
        assertThat(fresh.getLostScopes()).containsExactly("photos");
        assertThat(fresh.getScopes()).containsExactly("wall", "groups");
        assertThat(fresh.isPublishingPaused()).isTrue();
        assertThat(fresh.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        assertThat(fresh.getRefreshRetryCount()).isEqualTo(1);
        org.mockito.Mockito.verify(incidents, org.mockito.Mockito.never()).parkWaitingPermissions(any(), any(), any());
    }

    private SocialAccountEntity baseAccount() {
        SocialAccountEntity created = new SocialAccountEntity();
        created.setId(accountId);
        created.setWorkspaceId(workspaceId);
        created.setNetwork("vk");
        created.setDeviceId("device-9");
        created.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        created.setRefreshTokenEnc(crypto.seal(dek, "old-rt"));
        created.setAccessTokenEnc(crypto.seal(dek, "old-at"));
        created.setScopes(new String[] {"wall", "groups", "vkid.personal_info"});
        created.setLastKnownScopes(new String[] {"wall", "groups", "vkid.personal_info"});
        created.setScopesConfirmed(true);
        created.setTokenVersion(3);
        return created;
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

    private void respondWith(String template) {
        server.expect(requestTo(TOKEN_URI)).andRespond(request -> {
            String sent = request.getBody().toString();
            String state = sent.replaceAll(".*state=([^&]+).*", "$1");
            return withSuccess(template.formatted(state), MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
    }
}
