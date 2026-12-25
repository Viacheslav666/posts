package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.api.error.ApiException;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkBotConfigEntity;
import ru.posts.persistence.entity.VkBotEventLogEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkBotConfigRepository;
import ru.posts.persistence.repository.VkBotEventLogRepository;

@ExtendWith(MockitoExtension.class)
class VkBotCallbackServiceTest {

    @Mock
    ChannelRepository channelRepository;

    @Mock
    VkBotConfigRepository configRepository;

    @Mock
    VkBotEventLogRepository eventLogRepository;

    @Mock
    VkBotDispatcher dispatcher;

    VkBotCallbackService service;
    ChannelEntity channel;
    VkBotConfigEntity first;
    VkBotConfigEntity wiki;
    UUID channelId = UUID.fromString("01940000-0000-7000-8000-000000000101");

    @BeforeEach
    void setUp() {
        service = new VkBotCallbackService(channelRepository, configRepository, eventLogRepository, dispatcher);
        channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setWorkspaceId(UUID.fromString("01940000-0000-7000-8000-000000000201"));
        channel.setExternalId("12345");
        first = config("first_comment", true);
        wiki = config("wikipedia", true);
    }

    @Test
    void confirmationReturnsStoredCode() {
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(configRepository.findByChannelId(channelId)).thenReturn(List.of(first));
        ObjectNode body = new ObjectMapper().createObjectNode();
        body.put("type", "confirmation");
        body.put("group_id", 12345);

        assertThat(service.handle(channelId, body)).isEqualTo("confirm-code");
        verify(dispatcher, never()).dispatch(any(), any(), any(), any());
    }

    @Test
    void rejectsInvalidSecret() {
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(configRepository.findByChannelId(channelId)).thenReturn(List.of(first));
        ObjectNode body = new ObjectMapper().createObjectNode();
        body.put("type", "message_new");
        body.put("secret", "wrong");
        body.put("group_id", 12345);

        assertThatThrownBy(() -> service.handle(channelId, body)).isInstanceOf(ApiException.class);
    }

    @Test
    void dispatchesEnabledCombinableBotsAndDedupsEventId() {
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(configRepository.findByChannelId(channelId)).thenReturn(List.of(first, wiki));
        when(eventLogRepository.findFirstByChannelIdAndEventId(channelId, "evt-1"))
                .thenReturn(Optional.empty());
        when(eventLogRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(configRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ObjectNode body = new ObjectMapper().createObjectNode();
        body.put("type", "message_new");
        body.put("secret", "callback-secret");
        body.put("group_id", 12345);
        body.put("event_id", "evt-1");

        assertThat(service.handle(channelId, body)).isEqualTo("ok");
        verify(dispatcher).dispatch(channel, first, "message_new", body);
        verify(dispatcher).dispatch(channel, wiki, "message_new", body);

        when(eventLogRepository.findFirstByChannelIdAndEventId(channelId, "evt-1"))
                .thenReturn(Optional.of(new VkBotEventLogEntity()));
        assertThat(service.handle(channelId, body)).isEqualTo("ok");
        verify(dispatcher, times(1)).dispatch(channel, first, "message_new", body);
    }

    private VkBotConfigEntity config(String type, boolean enabled) {
        VkBotConfigEntity entity = new VkBotConfigEntity();
        entity.setId(UUID.randomUUID());
        entity.setWorkspaceId(channel.getWorkspaceId());
        entity.setChannelId(channelId);
        entity.setBotType(type);
        entity.setEnabled(enabled);
        entity.setCallbackSecret("callback-secret");
        entity.setConfirmationCode("confirm-code");
        return entity;
    }
}
