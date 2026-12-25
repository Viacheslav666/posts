package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.inbound.ApiTokenResolver;
import ru.posts.api.web.dto.bots.VkBotDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkBotConfigEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkBotConfigRepository;
import ru.posts.persistence.repository.VkBotEventLogRepository;
import ru.posts.social.inbound.client.VkCallbackClient;

@ExtendWith(MockitoExtension.class)
class VkBotConfigServiceTest {

    @Mock
    WorkspaceAccessService access;

    @Mock
    VkBotConfigRepository configRepository;

    @Mock
    VkBotEventLogRepository eventLogRepository;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    WorkspaceTokenVault tokenVault;

    @Mock
    ApiTokenResolver tokenResolver;

    @Mock
    VkCallbackClient vkCallbackClient;

    VkBotConfigService service;
    UUID userId = UUID.fromString("01940000-0000-7000-8000-000000000001");
    UUID workspaceId = UUID.fromString("01940000-0000-7000-8000-000000000201");
    UUID channelId = UUID.fromString("01940000-0000-7000-8000-000000000101");
    ChannelEntity channel;
    VkBotConfigEntity chatbot;

    @BeforeEach
    void setUp() {
        service = new VkBotConfigService(
                access,
                configRepository,
                eventLogRepository,
                channelRepository,
                tokenVault,
                tokenResolver,
                vkCallbackClient,
                "http://127.0.0.1:8080");
        channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setWorkspaceId(workspaceId);
        channel.setNetwork("vk");
        channel.setTitle("Новости");
        chatbot = config(VkBotTypes.CHATBOT, true);
    }

    @Test
    void rejectsSecondEnabledPrimaryMessageBot() {
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(configRepository.findByChannelIdAndBotType(channelId, VkBotTypes.ANON_CHAT))
                .thenReturn(Optional.empty());
        when(configRepository.findByChannelIdAndEnabledTrue(channelId)).thenReturn(List.of(chatbot));

        assertThatThrownBy(() -> service.create(
                        userId,
                        new VkBotDtos.VkBotConfigCreate(
                                workspaceId, channelId, VkBotTypes.ANON_CHAT, true, Map.of(), null)))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException ex = (ApiException) error;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getCode()).isEqualTo(ProblemCodes.CONFLICT);
                });
        verify(configRepository, never()).save(any());
    }

    @Test
    void allowsCombinableBotAlongsidePrimary() {
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(configRepository.findByChannelIdAndBotType(channelId, VkBotTypes.WIKIPEDIA))
                .thenReturn(Optional.empty());
        when(configRepository.findByChannelIdAndEnabledTrue(channelId)).thenReturn(List.of(chatbot));
        when(configRepository.findByChannelId(channelId)).thenReturn(List.of(chatbot));
        when(configRepository.save(any(VkBotConfigEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findById(channelId)).thenReturn(Optional.of(channel));

        VkBotDtos.VkBotConfig created = service.create(
                userId,
                new VkBotDtos.VkBotConfigCreate(workspaceId, channelId, VkBotTypes.WIKIPEDIA, true, Map.of(), null));

        assertThat(created.botType()).isEqualTo(VkBotTypes.WIKIPEDIA);
        assertThat(created.enabled()).isTrue();
    }

    @Test
    void rejectsEnablingPrimaryWhenAnotherPrimaryIsOn() {
        VkBotConfigEntity voice = config(VkBotTypes.VOICE, false);
        when(configRepository.findById(voice.getId())).thenReturn(Optional.of(voice));
        when(configRepository.findByChannelIdAndEnabledTrue(channelId)).thenReturn(List.of(chatbot));

        assertThatThrownBy(() -> service.patch(userId, voice.getId(), new VkBotDtos.VkBotConfigPatch(true, null, null)))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getCode())
                .isEqualTo(ProblemCodes.CONFLICT);
        verify(configRepository, never()).save(any());
    }

    private VkBotConfigEntity config(String botType, boolean enabled) {
        VkBotConfigEntity entity = new VkBotConfigEntity();
        entity.setId(UUID.randomUUID());
        entity.setWorkspaceId(workspaceId);
        entity.setChannelId(channelId);
        entity.setBotType(botType);
        entity.setEnabled(enabled);
        entity.setConfigJson(Map.of());
        entity.setCallbackSecret("secret");
        entity.setConfirmationCode("code");
        return entity;
    }
}
