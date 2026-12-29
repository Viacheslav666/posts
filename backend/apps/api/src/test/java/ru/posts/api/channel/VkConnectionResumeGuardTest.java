package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.posts.api.error.ApiException;
import ru.posts.api.web.dto.channel.ChannelDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.repository.ChannelConnectStateRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.TelegramBotRepository;

class VkConnectionResumeGuardTest {

    private final UUID userId = UUID.fromString("019a0000-0002-7000-8000-000000000011");
    private final UUID workspaceId = UUID.fromString("019a0000-0002-7000-8000-000000000012");
    private final UUID accountId = UUID.fromString("019a0000-0002-7000-8000-000000000013");

    private WorkspaceAccessService access;
    private SocialAccountRepository accounts;
    private ChannelRepository channels;
    private VkAccountIncidentJdbc incidents;
    private ChannelServiceImpl service;

    @BeforeEach
    void setUp() {
        access = mock(WorkspaceAccessService.class);
        accounts = mock(SocialAccountRepository.class);
        channels = mock(ChannelRepository.class);
        incidents = mock(VkAccountIncidentJdbc.class);
        service = new ChannelServiceImpl(
                access,
                channels,
                accounts,
                mock(ChannelConnectStateRepository.class),
                mock(TelegramBotRepository.class),
                mock(PlanLimitService.class),
                mock(WorkspaceTokenVault.class),
                mock(SocialConnectClient.class),
                mock(ChannelProperties.class),
                mock(VkSocialAccountTokenRefreshService.class),
                mock(ru.posts.api.workspace.AuditRecorder.class),
                mock(OutboxRepository.class),
                mock(PublicationRepository.class),
                incidents);
        when(channels.findBySocialAccountIdAndDeletedAtIsNull(accountId)).thenReturn(List.of());
    }

    @Test
    void resumeRequiresRestoredWallRight() {
        SocialAccountEntity account = account("MISSING_REQUIRED_SCOPES", new String[] {"groups"}, true);
        when(accounts.findByWorkspaceId(workspaceId)).thenReturn(List.of(account));
        when(incidents.countWaitingPermissions(accountId)).thenReturn(2);

        assertThatThrownBy(() -> service.resumeVkPublications(
                        userId, workspaceId, new ChannelDtos.ResumeVkPublicationsRequest(accountId, true), null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("восстановите разрешения");
        verify(incidents, never()).resumeWaitingPermissions(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void overdueResumeAsksForConfirmation() {
        SocialAccountEntity account = account("ACTIVE", new String[] {"wall", "groups", "photos"}, false);
        when(accounts.findByWorkspaceId(workspaceId)).thenReturn(List.of(account));
        when(incidents.countWaitingPermissions(accountId)).thenReturn(2);
        when(incidents.countOverdueWaitingPermissions(eq(accountId), any())).thenReturn(1);
        when(incidents.countLinkedChannels(accountId)).thenReturn(1);

        assertThatThrownBy(() -> service.resumeVkPublications(
                        userId, workspaceId, new ChannelDtos.ResumeVkPublicationsRequest(accountId, false), null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("просрочена");
        verify(incidents, never()).resumeWaitingPermissions(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void confirmedResumeMovesWaitingPublicationsWithoutDuplicates() {
        SocialAccountEntity account = account("ACTIVE", new String[] {"wall", "groups", "photos"}, false);
        when(accounts.findByWorkspaceId(workspaceId)).thenReturn(List.of(account));
        when(incidents.countWaitingPermissions(accountId)).thenReturn(2);
        when(incidents.countOverdueWaitingPermissions(eq(accountId), any())).thenReturn(1);
        when(incidents.countLinkedChannels(accountId)).thenReturn(3);
        when(incidents.resumeWaitingPermissions(accountId, account.getScopes(), true))
                .thenReturn(2);

        ChannelDtos.ResumeVkPublicationsResponse response = service.resumeVkPublications(
                userId, workspaceId, new ChannelDtos.ResumeVkPublicationsRequest(accountId, true), null);

        assertThat(response.resumedCount()).isEqualTo(2);
        assertThat(response.message()).contains("10-20");
        assertThat(response.message()).doesNotContain("—");
        verify(incidents).resumeWaitingPermissions(accountId, account.getScopes(), true);
    }

    private SocialAccountEntity account(String state, String[] scopes, boolean paused) {
        SocialAccountEntity account = new SocialAccountEntity();
        account.setId(accountId);
        account.setWorkspaceId(workspaceId);
        account.setNetwork("vk");
        account.setConnectionState(state);
        account.setScopes(scopes);
        account.setRequestedScopes(new String[] {"wall", "groups", "photos", "video", "docs"});
        account.setLostScopes(new String[0]);
        account.setScopesConfirmed(true);
        account.setPublishingPaused(paused);
        account.setStatus("active");
        return account;
    }
}
