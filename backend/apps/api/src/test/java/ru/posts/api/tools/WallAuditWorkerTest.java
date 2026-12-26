package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.WallAuditFindingEntity;
import ru.posts.persistence.entity.WallAuditJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.WallAuditFindingRepository;
import ru.posts.persistence.repository.WallAuditJobRepository;

@ExtendWith(MockitoExtension.class)
class WallAuditWorkerTest {

    @Mock
    WallAuditJobRepository jobRepository;

    @Mock
    WallAuditFindingRepository findingRepository;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    VkToolsTokenResolver tokens;

    @Mock
    VkToolsVkClient vk;

    private WallAuditWorker worker;
    private WallAuditJobEntity job;
    private ChannelEntity channel;
    private ChannelEntity second;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        worker = new WallAuditWorker(
                jobRepository, findingRepository, channelRepository, tokens, vk, new VkToolsProperties());
        channel = channel("019a0000-1111-7000-8000-000000000001", "123", "Новости");
        second = channel("019a0000-1111-7000-8000-000000000002", "456", "Афиша");
        job = new WallAuditJobEntity();
        job.setId(UUID.fromString("019a0000-2222-7000-8000-000000000001"));
        job.setWorkspaceId(UUID.fromString("019a0000-3333-7000-8000-000000000001"));
        job.setStatus("queued");
        job.setChannelIds(List.of(channel.getId().toString(), second.getId().toString()));
        job.setTriggerWords(List.of("займ"));
        job.setSearchAds(true);
        job.setDailyLimit(100);
        job.setCommunitiesTotal(2);
        job.setPostedFrom(LocalDate.now(ZoneOffset.UTC).minusYears(1));
    }

    @Test
    void savesMatchingPostsAndStopsAtConfiguredDate() {
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.findByWorkspaceIdAndOwnerIdAndPostId(any(), eq(-123L), eq(10L)))
                .thenReturn(Optional.empty());
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ObjectNode response = mapper.createObjectNode();
        ArrayNode items = response.putArray("items");
        ObjectNode fresh = items.addObject();
        fresh.put("id", 10);
        fresh.put("owner_id", -123);
        fresh.put("date", Instant.now().getEpochSecond());
        fresh.put("text", "Быстрый займ");
        ObjectNode old = items.addObject();
        old.put("id", 11);
        old.put("owner_id", -123);
        old.put("date", Instant.now().minusSeconds(400L * 24 * 3600).getEpochSecond());
        old.put("text", "Старый займ");
        when(vk.call(eq("token"), eq("rate"), eq("wall.get"), anyMap())).thenReturn(response);

        worker.processScan(job.getId());

        assertThat(job.getStatus()).isEqualTo("running");
        assertThat(job.getCommunitiesChecked()).isEqualTo(1);
        assertThat(job.getCursorChannelIndex()).isEqualTo(1);
        assertThat(job.getCheckedChannelIds()).containsExactly(channel.getId().toString());
        assertThat(job.getFindingsCount()).isEqualTo(1);
    }

    @Test
    void pausesOnCaptchaWithoutLosingCursor() {
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(vk.call(eq("token"), eq("rate"), eq("wall.get"), anyMap()))
                .thenThrow(new VkToolsVkException(VkToolsVkException.CAPTCHA_NEEDED, "wall.get", "captcha"));

        worker.processScan(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused_captcha");
        assertThat(job.getCursorChannelIndex()).isEqualTo(0);
        assertThat(job.getCommunitiesChecked()).isEqualTo(0);
    }

    @Test
    void keepsCursorWhenVkConnectionDrops() {
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(vk.call(eq("token"), eq("rate"), eq("wall.get"), anyMap()))
                .thenThrow(new VkToolsVkException(null, "wall.get", "Сеть VK недоступна"));

        worker.processScan(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused");
        assertThat(job.getErrorCode()).isEqualTo(WallAuditWorker.VK_NETWORK);
        assertThat(job.getCursorChannelIndex()).isEqualTo(0);
        assertThat(job.getCommunitiesChecked()).isEqualTo(0);
        assertThat(job.getCheckedChannelIds()).isEmpty();
    }

    @Test
    void keepsCursorWhenTokenIsMissing() {
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenThrow(new ApiException(
                        HttpStatus.CONFLICT, ProblemCodes.CHANNEL_REAUTH_REQUIRED, "Подключите аккаунт VK"));

        worker.processScan(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused");
        assertThat(job.getErrorCode()).isEqualTo(ProblemCodes.CHANNEL_REAUTH_REQUIRED);
        assertThat(job.getCursorChannelIndex()).isEqualTo(0);
    }

    @Test
    void resumesSameCommunityAfterVkReconnect() {
        job.setStatus("paused");
        job.setErrorCode(WallAuditWorker.VK_DISCONNECTED);
        when(jobRepository.findByStatusInOrderByCreatedAtAsc(List.of("paused"))).thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));

        worker.autoResumeDisconnected();

        assertThat(job.getStatus()).isEqualTo("queued");
        assertThat(job.getCursorChannelIndex()).isEqualTo(0);
        assertThat(job.getErrorCode()).isNull();
    }

    @Test
    void skipsCommunitiesAlreadyCheckedInTheRound() {
        job.setCheckedChannelIds(List.of(channel.getId().toString()));
        job.setCursorChannelIndex(0);
        job.setCommunitiesChecked(1);
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(second.getId())).thenReturn(Optional.of(second));
        when(tokens.requireChannelToken(second))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        ObjectNode response = mapper.createObjectNode();
        response.putArray("items");
        when(vk.call(eq("token"), eq("rate"), eq("wall.get"), anyMap())).thenReturn(response);

        worker.processScan(job.getId());

        verify(channelRepository).findByIdAndDeletedAtIsNull(second.getId());
        verify(channelRepository, never()).findByIdAndDeletedAtIsNull(channel.getId());
        assertThat(job.getCheckedChannelIds())
                .containsExactly(channel.getId().toString(), second.getId().toString());
        assertThat(job.getStatus()).isEqualTo("succeeded");
    }

    @Test
    void deletesQueuedFindingThroughVkWallDelete() {
        WallAuditFindingEntity finding = new WallAuditFindingEntity();
        finding.setId(UUID.fromString("019a0000-4444-7000-8000-000000000001"));
        finding.setWorkspaceId(job.getWorkspaceId());
        finding.setChannelId(channel.getId());
        finding.setOwnerId(-123L);
        finding.setPostId(10L);
        finding.setStatus("delete_queued");
        when(findingRepository.findByStatusOrderByUpdatedAtAsc(eq("delete_queued"), any()))
                .thenReturn(List.of(finding));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap())).thenReturn(mapper.createObjectNode());

        worker.processOnce();

        ArgumentCaptor<java.util.Map<String, String>> params = ArgumentCaptor.forClass(java.util.Map.class);
        verify(vk).call(eq("token"), eq("rate"), eq("wall.delete"), params.capture());
        assertThat(params.getValue()).containsEntry("owner_id", "-123").containsEntry("post_id", "10");
        assertThat(finding.getStatus()).isEqualTo("deleted");
    }

    private static ChannelEntity channel(String id, String externalId, String title) {
        ChannelEntity entity = new ChannelEntity();
        entity.setId(UUID.fromString(id));
        entity.setExternalId(externalId);
        entity.setTitle(title);
        entity.setType("group");
        entity.setNetwork("vk");
        return entity;
    }
}
