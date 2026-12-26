package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.api.auth.ClientRequestContext;
import ru.posts.api.web.dto.channel.ChannelDtos;
import ru.posts.api.web.dto.common.ApiEnums;
import ru.posts.api.web.dto.common.CursorPage;
import ru.posts.api.workspace.AuditRecorder;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.ChannelConnectStateEntity;
import ru.posts.persistence.repository.ChannelConnectStateRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.TelegramBotRepository;

@ExtendWith(MockitoExtension.class)
class ChannelConnectBulkTest {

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

    private ChannelServiceImpl service;
    private UUID userId;
    private UUID workspaceId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        workspaceId = UUID.randomUUID();
        ChannelProperties properties = new ChannelProperties();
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

        ChannelConnectStateEntity state = new ChannelConnectStateEntity();
        state.setState("state");
        state.setUserId(userId);
        state.setWorkspaceId(workspaceId);
        state.setNetwork("vk");
        state.setRedirectUri("https://socialposts.ru/cb");
        state.setCodeVerifier("verifier");
        state.setExpiresAt(Instant.now().plus(10, ChronoUnit.MINUTES));
        when(connectStateRepository.lockByState("state")).thenReturn(Optional.of(state));
        lenient().when(tokenVault.seal(any(), any())).thenReturn(new byte[] {1});
        lenient().when(socialAccountRepository.findByWorkspaceId(any())).thenReturn(List.of());
        lenient().when(socialAccountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient()
                .when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(any()))
                .thenReturn(List.of());
        lenient()
                .when(channelRepository.findByWorkspaceIdAndNetworkAndExternalId(any(), any(), any()))
                .thenReturn(Optional.empty());
        lenient().when(channelRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(planLimitService.effectiveChannelLimit(workspaceId)).thenReturn(3000);
        when(planLimitService.remainingChannelSlots(workspaceId)).thenReturn(3000);
    }

    @Test
    void connectCallbackAcceptsMoreThanOneThousandVkGroups() {
        List<SocialConnectClient.RemoteChannel> remotes = IntStream.rangeClosed(1, 1500)
                .mapToObj(id ->
                        new SocialConnectClient.RemoteChannel("-" + id, "group", "G" + id, null, "g" + id, true, null))
                .toList();
        when(connectClient.exchangeVk(any(), any(), any(), any(), any()))
                .thenReturn(new SocialConnectClient.OAuthToken(
                        "vk2.a.token", "rt", Instant.now().plusSeconds(3600), "42", "Admin", new String[] {
                            "wall", "groups"
                        }));
        when(connectClient.listVkAdminTargets(any(), any())).thenReturn(remotes);

        CursorPage.ChannelPage page = service.connectCallback(
                userId,
                ApiEnums.Network.vk,
                new ChannelDtos.ChannelConnectCallbackRequest(
                        "code", "state", workspaceId, null, "device", null, null, null, null, null),
                new ClientRequestContext("127.0.0.1", "test"));

        assertThat(page.items()).hasSize(1500);
        assertThat(page.skippedGroups()).isEmpty();
        assertThat(page.notice()).isNull();
    }
}
