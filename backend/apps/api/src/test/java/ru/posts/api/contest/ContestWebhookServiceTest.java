package ru.posts.api.contest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.api.inbound.ApiTokenResolver;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkContestAttemptEntity;
import ru.posts.persistence.entity.VkContestEntity;
import ru.posts.persistence.repository.ChannelEventSubscriptionRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkContestAttemptRepository;
import ru.posts.persistence.repository.VkContestRepository;

@ExtendWith(MockitoExtension.class)
class ContestWebhookServiceTest {

    @Mock
    ChannelRepository channelRepository;

    @Mock
    ChannelEventSubscriptionRepository subscriptionRepository;

    @Mock
    VkContestRepository contestRepository;

    @Mock
    VkContestAttemptRepository attemptRepository;

    @Mock
    WorkspaceTokenVault tokenVault;

    @Mock
    ApiTokenResolver tokenResolver;

    @Mock
    ContestVkClient vkClient;

    ContestWebhookService service;
    UUID contestId;
    UUID channelId;
    VkContestEntity contest;
    ChannelEntity channel;

    @BeforeEach
    void setUp() {
        service = new ContestWebhookService(
                channelRepository,
                subscriptionRepository,
                contestRepository,
                attemptRepository,
                tokenVault,
                tokenResolver,
                vkClient);
        contestId = UUID.randomUUID();
        channelId = UUID.randomUUID();
        contest = new VkContestEntity();
        contest.setId(contestId);
        contest.setChannelId(channelId);
        contest.setContestType("safe");
        contest.setEnabled(true);
        contest.setMaxAttemptsPerUser(1);
        contest.setConfigJson(Map.of("code", "2580"));
        Map<String, Object> prize = new LinkedHashMap<>();
        prize.put("title", "Сейф");
        prize.put("remaining", 1);
        prize.put("count", 1);
        contest.setPrizesJson(new ArrayList<>(List.of(prize)));
        contest.setPostId("10");
        channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setExternalId("123");
        channel.setType("group");
        channel.setNetwork("vk");
    }

    @Test
    void awardsPrizeAndDecrementsPool() {
        when(contestRepository.findByIdForUpdate(contestId)).thenReturn(Optional.of(contest));
        when(attemptRepository.findByContestIdAndCommentId(contestId, "77")).thenReturn(Optional.empty());
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(tokenResolver.groupToken(channel)).thenReturn("token");
        when(attemptRepository.countByContestIdAndVkUserId(contestId, "42")).thenReturn(0L);
        when(attemptRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.processAttempt(contestId, channelId, 42L, "77", "2580", -123L);

        ArgumentCaptor<VkContestAttemptEntity> captor = ArgumentCaptor.forClass(VkContestAttemptEntity.class);
        verify(attemptRepository).save(captor.capture());
        assertThat(captor.getValue().getResultStatus()).isEqualTo("win");
        assertThat(captor.getValue().getPrizeWon()).isEqualTo("Сейф");
        assertThat(contest.getPrizesJson().get(0).get("remaining")).isEqualTo(0);
        verify(vkClient).createComment(eq(-123L), eq(10L), eq(77L), anyString(), eq("token"), eq(channelId.toString()));
    }

    @Test
    void rejectsWhenAttemptLimitReached() {
        when(contestRepository.findByIdForUpdate(contestId)).thenReturn(Optional.of(contest));
        when(attemptRepository.findByContestIdAndCommentId(contestId, "78")).thenReturn(Optional.empty());
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(tokenResolver.groupToken(channel)).thenReturn("token");
        when(attemptRepository.countByContestIdAndVkUserId(contestId, "42")).thenReturn(1L);
        when(attemptRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.processAttempt(contestId, channelId, 42L, "78", "2580", -123L);

        ArgumentCaptor<VkContestAttemptEntity> captor = ArgumentCaptor.forClass(VkContestAttemptEntity.class);
        verify(attemptRepository).save(captor.capture());
        assertThat(captor.getValue().getResultStatus()).isEqualTo("limit_exceeded");
        verify(contestRepository, never()).save(contest);
        verify(vkClient).createComment(anyLong(), anyLong(), any(), anyString(), anyString(), anyString());
    }
}
