package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import ru.posts.api.auth.ClientRequestContext;
import ru.posts.api.web.dto.channel.ChannelDtos;
import ru.posts.api.web.dto.common.ApiEnums;
import ru.posts.api.web.dto.common.CursorPage;
import ru.posts.api.workspace.AuditRecorder;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.ChannelConnectStateEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.OutboxEntity;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.repository.ChannelConnectStateRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.TelegramBotRepository;
import ru.posts.social.vk.VkWallPostGate;

@ExtendWith(MockitoExtension.class)
class VkChannelWallPermissionTest {

    @Mock
    private WorkspaceAccessService access;

    @Mock
    private ChannelRepository channelRepository;

    @Mock
    private SocialAccountRepository socialAccountRepository;

    @Mock
    private ChannelConnectStateRepository connectStateRepository;

    @Mock
    private PlanLimitService planLimitService;

    @Mock
    private WorkspaceTokenVault tokenVault;

    @Mock
    private SocialConnectClient connectClient;

    @Mock
    private VkSocialAccountTokenRefreshService vkRefresh;

    @Mock
    private AuditRecorder auditRecorder;

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private PublicationRepository publicationRepository;

    private ChannelProperties properties;
    private ChannelServiceImpl service;
    private UUID userId;
    private UUID workspaceId;
    private UUID channelId;
    private UUID accountId;
    private SocialAccountEntity account;
    private ChannelEntity channel;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        workspaceId = UUID.randomUUID();
        channelId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        properties = new ChannelProperties();
        properties.setVkTokenUri("https://id.vk.ru/oauth2/auth");
        properties.setVkAuthorizationUri("https://id.vk.ru/authorize");
        service = new ChannelServiceImpl(
                access,
                channelRepository,
                socialAccountRepository,
                connectStateRepository,
                mock(TelegramBotRepository.class),
                planLimitService,
                tokenVault,
                connectClient,
                properties,
                vkRefresh,
                auditRecorder,
                outboxRepository,
                publicationRepository);

        lenient().when(connectStateRepository.lockByState("state")).thenReturn(Optional.of(connectState()));
        lenient().when(tokenVault.seal(any(), any())).thenReturn(new byte[] {1});
        lenient().when(tokenVault.unseal(any(), any())).thenReturn("vk2.a.token");
        lenient().when(socialAccountRepository.findByWorkspaceId(any())).thenReturn(List.of());
        lenient().when(socialAccountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient()
                .when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(any()))
                .thenReturn(List.of());
        lenient()
                .when(channelRepository.findByWorkspaceIdAndNetworkAndExternalId(any(), any(), any()))
                .thenReturn(Optional.empty());
        lenient().when(channelRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(planLimitService.effectiveChannelLimit(any())).thenReturn(100);
        lenient().when(planLimitService.remainingChannelSlots(any())).thenReturn(10);
        lenient()
                .when(vkRefresh.ensureFresh(any(SocialAccountEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(publicationRepository.findLatestSucceeded(any())).thenReturn(List.of());
        lenient().when(publicationRepository.findLatestFailed(any())).thenReturn(List.of());
        lenient().when(connectClient.vkAppPermissions(any(), any())).thenReturn(OptionalInt.empty());

        account = new SocialAccountEntity();
        account.setId(accountId);
        account.setWorkspaceId(workspaceId);
        account.setNetwork("vk");
        account.setAccessTokenEnc(new byte[] {1});
        account.setScopes(new String[] {"wall", "groups"});
        account.setScopesConfirmed(true);

        channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setWorkspaceId(workspaceId);
        channel.setSocialAccountId(accountId);
        channel.setNetwork("vk");
        channel.setExternalId("-100");
        channel.setType("group");
        channel.setTitle("Group");
        channel.setStatus("active");
        channel.setCreatedAt(Instant.now());
    }

    @Test
    void finishOAuthMarksCommunityNoPermissionsWhenScopeOmitsWall() {
        ChannelDtos.Channel connected = connect(token(new String[] {"groups", "vkid.personal_info"}), group());

        assertThat(connected.status()).isEqualTo(ApiEnums.ChannelStatus.no_permissions);
        assertThat(connected.statusReason()).isEqualTo(ChannelServiceImpl.WALL_SCOPE_MISSING_REASON);
        assertThat(connected.statusReason()).doesNotContain("—");
    }

    @Test
    void finishOAuthKeepsCommunityActiveWhenWallIsGranted() {
        ChannelDtos.Channel connected = connect(token(new String[] {"wall", "groups"}), group());

        assertThat(connected.status()).isEqualTo(ApiEnums.ChannelStatus.active);
        assertThat(connected.statusReason()).isNull();
    }

    @Test
    void finishOAuthStoresRequestedPublishingScopesAndOriginalRedirectUri() {
        properties.setVkScopes("groups wall photos video docs");
        connect(token(new String[] {"wall", "groups", "photos", "video", "docs"}), group());

        ArgumentCaptor<SocialAccountEntity> saved = ArgumentCaptor.forClass(SocialAccountEntity.class);
        verify(socialAccountRepository).save(saved.capture());
        assertThat(saved.getValue().getRequestedScopes()).containsExactly("groups", "wall", "photos", "video", "docs");
        assertThat(saved.getValue().getOauthRedirectUri()).isEqualTo("https://socialposts.ru/cb");
    }

    @Test
    void finishOAuthKeepsCurrentBehaviorWhenScopeIsAbsent() {
        ChannelDtos.Channel connected = connect(token(null), group());

        assertThat(connected.status()).isEqualTo(ApiEnums.ChannelStatus.active);
        assertThat(connected.statusReason()).isNull();
    }

    @Test
    void finishOAuthKeepsPersonalProfileOnTheWallPostGateMessage() {
        ChannelDtos.Channel connected = connect(token(new String[] {"wall", "groups"}), profile());

        assertThat(connected.status()).isEqualTo(ApiEnums.ChannelStatus.no_permissions);
        assertThat(connected.statusReason()).isEqualTo(VkWallPostGate.BLOCK_MESSAGE);
    }

    @Test
    void reconnectWithWallReturnsTheChannelToActive() {
        ChannelEntity existing = new ChannelEntity();
        existing.setId(UUID.randomUUID());
        existing.setWorkspaceId(workspaceId);
        existing.setNetwork("vk");
        existing.setExternalId("-100");
        existing.setType("group");
        existing.setTitle("Group");
        existing.setStatus("no_permissions");
        existing.setStatusReason(ChannelServiceImpl.WALL_SCOPE_MISSING_REASON);
        existing.setCreatedAt(Instant.now());
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(List.of(existing));
        when(channelRepository.findByWorkspaceIdAndNetworkAndExternalId(workspaceId, "vk", "-100"))
                .thenReturn(Optional.of(existing));

        ChannelDtos.Channel connected = connect(token(new String[] {"wall", "groups"}), group());

        assertThat(connected.status()).isEqualTo(ApiEnums.ChannelStatus.active);
        assertThat(connected.statusReason()).isNull();
        assertThat(existing.getStatus()).isEqualTo("active");
    }

    @Test
    void finishOAuthOutsideVkIdModeDoesNotRequireWallInTheToken() {
        properties.setVkTokenUri("http://emulator:8090/oauth/vk/token");
        properties.setVkAuthorizationUri("http://emulator:8090/oauth/vk/authorize");

        ChannelDtos.Channel connected = connect(token(new String[] {"groups"}), group());

        assertThat(connected.status()).isEqualTo(ApiEnums.ChannelStatus.active);
    }

    @Test
    void codeExchangeLogNamesTheScopeAndOmitsSecrets() {
        Logger logger = (Logger) LoggerFactory.getLogger(ChannelServiceImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.INFO);
        try {
            connect(token(new String[] {"groups"}), group());
            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertThat(logs).contains("VK ID code exchange: socialAccount=42 scope=groups");
            assertThat(logs).doesNotContain("vk2.a.LEAKEDACCESS");
            assertThat(logs).doesNotContain("rt-leak");
            assertThat(logs).doesNotContain("code-leak");
            assertThat(logs).doesNotContain("device-leak");
            assertThat(logs).doesNotContain("verifier-leak");
            assertThat(logs).doesNotContain("LEAKED_NAME");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void checkMarksCommunityNoPermissionsWhenTheWallBitIsMissing() {
        readyCommunity(new String[] {"wall", "groups"}, true);
        when(connectClient.callVk(eq("groups.getById"), any(), any()))
                .thenReturn(new SocialConnectClient.VkCallResult(true, null, null));
        when(connectClient.vkAppPermissions(any(), any())).thenReturn(OptionalInt.of(0));

        ChannelDtos.ChannelCheckResponse response = check();

        assertThat(response.status()).isEqualTo(ApiEnums.ChannelStatus.no_permissions);
        assertThat(response.statusReason()).isEqualTo(ChannelServiceImpl.WALL_SCOPE_MISSING_REASON);
        assertThat(response.diagnostics().reauthRecommended()).isFalse();
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void checkMarksCommunityActiveWhenTheWallBitIsPresent() {
        readyCommunity(new String[] {"wall", "groups"}, true);
        when(connectClient.callVk(eq("groups.getById"), any(), any()))
                .thenReturn(new SocialConnectClient.VkCallResult(true, null, null));
        when(connectClient.vkAppPermissions(any(), any()))
                .thenReturn(OptionalInt.of(ChannelServiceImpl.VK_WALL_PERMISSION_BIT | 4));

        ChannelDtos.ChannelCheckResponse response = check();

        assertThat(response.status()).isEqualTo(ApiEnums.ChannelStatus.active);
        assertThat(response.statusReason()).isNull();
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void checkTrustsConfirmedScopesWithoutWallEvenWhenTheBitIsPresent() {
        readyCommunity(new String[] {"groups"}, true);
        when(connectClient.callVk(eq("groups.getById"), any(), any()))
                .thenReturn(new SocialConnectClient.VkCallResult(true, null, null));
        when(connectClient.vkAppPermissions(any(), any()))
                .thenReturn(OptionalInt.of(ChannelServiceImpl.VK_WALL_PERMISSION_BIT));

        ChannelDtos.ChannelCheckResponse response = check();

        assertThat(response.status()).isEqualTo(ApiEnums.ChannelStatus.no_permissions);
        assertThat(response.statusReason()).isEqualTo(ChannelServiceImpl.WALL_SCOPE_MISSING_REASON);
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void checkUsesConfirmedScopesWhenAppPermissionsIsUnavailable() {
        readyCommunity(new String[] {"groups"}, true);
        when(connectClient.callVk(eq("groups.getById"), any(), any()))
                .thenReturn(new SocialConnectClient.VkCallResult(true, null, null));
        when(connectClient.vkAppPermissions(any(), any())).thenReturn(OptionalInt.empty());

        ChannelDtos.ChannelCheckResponse denied = check();
        assertThat(denied.status()).isEqualTo(ApiEnums.ChannelStatus.no_permissions);
        assertThat(denied.statusReason()).isEqualTo(ChannelServiceImpl.WALL_SCOPE_MISSING_REASON);
        verify(outboxRepository, never()).save(any());

        account.setScopes(new String[] {"wall", "groups"});
        account.setScopesConfirmed(true);
        ChannelDtos.ChannelCheckResponse allowed = check();
        assertThat(allowed.status()).isEqualTo(ApiEnums.ChannelStatus.active);

        account.setScopes(new String[] {"groups"});
        account.setScopesConfirmed(false);
        channel.setStatus("active");
        ChannelDtos.ChannelCheckResponse unconfirmed = check();
        assertThat(unconfirmed.status()).isEqualTo(ApiEnums.ChannelStatus.active);
    }

    @Test
    void checkStillRequiresReauthOnCode5() {
        readyCommunity(new String[] {"groups"}, true);
        when(connectClient.callVk(eq("groups.getById"), any(), any()))
                .thenReturn(new SocialConnectClient.VkCallResult(false, 5, "auth"));

        ChannelDtos.ChannelCheckResponse response = check();

        assertThat(response.status()).isEqualTo(ApiEnums.ChannelStatus.reauth_required);
        assertThat(response.statusReason()).isEqualTo("token_check_failed");
        ArgumentCaptor<OutboxEntity> event = ArgumentCaptor.forClass(OutboxEntity.class);
        verify(outboxRepository).save(event.capture());
        assertThat(event.getValue().getEventType()).isEqualTo("channel.reauth_required");
        verify(connectClient, never()).vkAppPermissions(any(), any());
    }

    @Test
    void checkDoesNotClearABlockedPersonalProfile() {
        channel.setExternalId("42");
        channel.setType("profile");
        readyCommunity(new String[] {"wall"}, true);
        when(connectClient.callVk(eq("users.get"), any(), any()))
                .thenReturn(new SocialConnectClient.VkCallResult(true, null, null));

        ChannelDtos.ChannelCheckResponse response = check();

        assertThat(response.status()).isEqualTo(ApiEnums.ChannelStatus.no_permissions);
        assertThat(response.statusReason()).isEqualTo(VkWallPostGate.BLOCK_MESSAGE);
        verify(connectClient, never()).vkAppPermissions(any(), any());
        verify(outboxRepository, never()).save(any());
    }

    private void readyCommunity(String[] scopes, boolean confirmed) {
        account.setScopes(scopes);
        account.setScopesConfirmed(confirmed);
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(socialAccountRepository.findById(accountId)).thenReturn(Optional.of(account));
    }

    private ChannelDtos.ChannelCheckResponse check() {
        return service.check(userId, channelId, new ClientRequestContext("127.0.0.1", "test"));
    }

    private ChannelDtos.Channel connect(
            SocialConnectClient.OAuthToken token, SocialConnectClient.RemoteChannel remote) {
        when(connectClient.exchangeVk(any(), any(), any(), any(), any())).thenReturn(token);
        when(connectClient.listVkAdminTargets(any(), any())).thenReturn(List.of(remote));
        CursorPage.ChannelPage page = service.connectCallback(
                userId, ApiEnums.Network.vk, callback(), new ClientRequestContext("127.0.0.1", "test"));
        assertThat(page.items()).hasSize(1);
        return page.items().getFirst();
    }

    private static SocialConnectClient.OAuthToken token(String[] scopes) {
        return new SocialConnectClient.OAuthToken(
                "vk2.a.LEAKEDACCESS", "rt-leak", Instant.now().plusSeconds(3600), "42", "LEAKED_NAME", scopes);
    }

    private static SocialConnectClient.RemoteChannel group() {
        return new SocialConnectClient.RemoteChannel("-100", "group", "Group", null, "group", true, null);
    }

    private static SocialConnectClient.RemoteChannel profile() {
        return new SocialConnectClient.RemoteChannel("42", "profile", "Profile", null, null, true, null);
    }

    private ChannelDtos.ChannelConnectCallbackRequest callback() {
        return new ChannelDtos.ChannelConnectCallbackRequest(
                "code-leak", "state", workspaceId, null, "device-leak", null, null, null, null, null);
    }

    private ChannelConnectStateEntity connectState() {
        ChannelConnectStateEntity state = new ChannelConnectStateEntity();
        state.setState("state");
        state.setUserId(userId);
        state.setWorkspaceId(workspaceId);
        state.setNetwork("vk");
        state.setRedirectUri("https://socialposts.ru/cb");
        state.setCodeVerifier("verifier-leak");
        state.setExpiresAt(Instant.now().plus(10, ChronoUnit.MINUTES));
        return state;
    }
}
