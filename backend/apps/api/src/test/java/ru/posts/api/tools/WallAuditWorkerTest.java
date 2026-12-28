package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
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
import ru.posts.persistence.repository.WallAuditGroupProgressRepository;
import ru.posts.persistence.repository.WallAuditJobRepository;

@ExtendWith(MockitoExtension.class)
class WallAuditWorkerTest {

    @Mock
    WallAuditJobRepository jobRepository;

    @Mock
    WallAuditFindingRepository findingRepository;

    @Mock
    WallAuditGroupProgressRepository progressRepository;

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
                jobRepository,
                findingRepository,
                progressRepository,
                channelRepository,
                tokens,
                vk,
                new VkToolsProperties());
        worker.useSleeper(millis -> {});
        org.mockito.Mockito.lenient()
                .when(progressRepository.findByWorkspaceIdAndChannelId(any(), any()))
                .thenReturn(Optional.empty());
        org.mockito.Mockito.lenient()
                .when(progressRepository.save(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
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
        job.setUpdatedAt(Instant.parse("2026-12-01T00:00:00Z"));
    }

    @AfterEach
    void tearDown() {
        worker.shutdown();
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
    void skipsPostsNewerThanEndDateAndKeepsPostsInsideRange() {
        job.setPostedFrom(LocalDate.parse("2023-05-01"));
        job.setPostedTo(LocalDate.parse("2024-05-01"));
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.findByWorkspaceIdAndOwnerIdAndPostId(any(), eq(-123L), eq(20L)))
                .thenReturn(Optional.empty());
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ObjectNode response = mapper.createObjectNode();
        ArrayNode items = response.putArray("items");
        ObjectNode tooNew = items.addObject();
        tooNew.put("id", 19);
        tooNew.put("owner_id", -123);
        tooNew.put("date", Instant.parse("2024-06-01T00:00:00Z").getEpochSecond());
        tooNew.put("text", "Слишком новый займ");
        ObjectNode inside = items.addObject();
        inside.put("id", 20);
        inside.put("owner_id", -123);
        inside.put("date", Instant.parse("2023-12-01T00:00:00Z").getEpochSecond());
        inside.put("text", "Займ внутри периода");
        ObjectNode tooOld = items.addObject();
        tooOld.put("id", 21);
        tooOld.put("owner_id", -123);
        tooOld.put("date", Instant.parse("2023-04-01T00:00:00Z").getEpochSecond());
        tooOld.put("text", "Старый займ");
        when(vk.call(eq("token"), eq("rate"), eq("wall.get"), anyMap())).thenReturn(response);

        worker.processScan(job.getId());

        ArgumentCaptor<WallAuditFindingEntity> saved = ArgumentCaptor.forClass(WallAuditFindingEntity.class);
        verify(findingRepository).save(saved.capture());
        assertThat(saved.getValue().getPostId()).isEqualTo(20L);
        assertThat(job.getCommunitiesChecked()).isEqualTo(1);
        verify(findingRepository, never()).findByWorkspaceIdAndOwnerIdAndPostId(any(), eq(-123L), eq(19L));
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
    void processOnceAdvancesEveryActiveWorkspaceJob() {
        WallAuditJobEntity other =
                job("019a0000-2222-7000-8000-000000000002", "019a0000-3333-7000-8000-000000000002", second);
        ChannelEntity thirdChannel = channel("019a0000-1111-7000-8000-000000000003", "789", "Анонсы");
        WallAuditJobEntity third =
                job("019a0000-2222-7000-8000-000000000003", "019a0000-3333-7000-8000-000000000003", thirdChannel);
        stubScanLookups(job, channel, "token-a", "rate-a");
        stubScanLookups(other, second, "token-b", "rate-b");
        stubScanLookups(third, thirdChannel, "token-c", "rate-c");
        when(findingRepository.findDistinctWorkspaceIdsByStatus("delete_queued"))
                .thenReturn(List.of());
        when(findingRepository.findDistinctWorkspaceIdsByStatus("deleting")).thenReturn(List.of());
        when(jobRepository.findByStatusInOrderByUpdatedAtAsc(List.of("queued", "running")))
                .thenReturn(List.of(job, other, third));
        when(jobRepository.findByStatusInOrderByCreatedAtAsc(List.of("paused_daily_limit")))
                .thenReturn(List.of());
        when(jobRepository.findByStatusInOrderByCreatedAtAsc(List.of("paused"))).thenReturn(List.of());
        when(jobRepository.findByDeleteRequestedTrueAndStatusIn(any())).thenReturn(List.of());
        ObjectNode empty = mapper.createObjectNode();
        empty.putArray("items");
        when(vk.call(eq("token-a"), eq("rate-a"), eq("wall.get"), anyMap())).thenReturn(empty);
        when(vk.call(eq("token-b"), eq("rate-b"), eq("wall.get"), anyMap())).thenReturn(empty);
        when(vk.call(eq("token-c"), eq("rate-c"), eq("wall.get"), anyMap())).thenReturn(empty);

        worker.processOnce();

        assertThat(job.getCommunitiesChecked()).isEqualTo(1);
        assertThat(other.getCommunitiesChecked()).isEqualTo(1);
        assertThat(third.getCommunitiesChecked()).isEqualTo(1);
        verify(vk).call(eq("token-a"), eq("rate-a"), eq("wall.get"), anyMap());
        verify(vk).call(eq("token-b"), eq("rate-b"), eq("wall.get"), anyMap());
        verify(vk).call(eq("token-c"), eq("rate-c"), eq("wall.get"), anyMap());
    }

    @Test
    void parallelDispatchRunsDifferentWorkspaceJobsTogether() throws Exception {
        VkToolsProperties properties = new VkToolsProperties();
        properties.setWallAuditWorkerThreads(2);
        worker.shutdown();
        worker = new WallAuditWorker(
                jobRepository, findingRepository, progressRepository, channelRepository, tokens, vk, properties);
        worker.useSleeper(millis -> {});
        WallAuditJobEntity other =
                job("019a0000-2222-7000-8000-000000000002", "019a0000-3333-7000-8000-000000000002", second);
        stubScanLookups(job, channel, "token-a", "rate-a");
        stubScanLookups(other, second, "token-b", "rate-b");
        when(jobRepository.findByStatusInOrderByUpdatedAtAsc(List.of("queued", "running")))
                .thenReturn(List.of(job, other));
        CountDownLatch bothStarted = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger inCall = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();
        when(vk.call(any(), any(), eq("wall.get"), anyMap())).thenAnswer(invocation -> {
            int now = inCall.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            bothStarted.countDown();
            if (!release.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("parallel scan timed out");
            }
            inCall.decrementAndGet();
            ObjectNode empty = mapper.createObjectNode();
            empty.putArray("items");
            return empty;
        });

        Thread dispatcher = new Thread(() -> worker.dispatchActiveScans(true));
        dispatcher.start();
        assertThat(bothStarted.await(2, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        dispatcher.join(2000);

        assertThat(maxConcurrent.get()).isGreaterThanOrEqualTo(2);
        assertThat(job.getCommunitiesChecked()).isEqualTo(1);
        assertThat(other.getCommunitiesChecked()).isEqualTo(1);
    }

    @Test
    void skipsJobAlreadyInFlight() throws Exception {
        stubScanLookups(job, channel, "token-a", "rate-a");
        when(jobRepository.findByStatusInOrderByUpdatedAtAsc(List.of("queued", "running")))
                .thenReturn(List.of(job));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(vk.call(eq("token-a"), eq("rate-a"), eq("wall.get"), anyMap())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            started.countDown();
            if (!release.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("in-flight scan timed out");
            }
            ObjectNode empty = mapper.createObjectNode();
            empty.putArray("items");
            return empty;
        });

        Thread first = new Thread(() -> worker.dispatchActiveScans(true));
        first.start();
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        worker.dispatchActiveScans(false);
        release.countDown();
        first.join(2000);

        assertThat(calls.get()).isEqualTo(1);
        assertThat(job.getCommunitiesChecked()).isEqualTo(1);
    }

    @Test
    void skipsVkDeleteWhenQueuedFindingWasReturnedToPending() {
        WallAuditFindingEntity finding = queuedFinding(-123L, 10L);
        WallAuditFindingEntity stopped = queuedFinding(-123L, 10L);
        stopped.setId(finding.getId());
        stopped.setStatus("pending");
        stubQueuedDeletes(finding);
        when(findingRepository.findById(finding.getId())).thenReturn(Optional.of(stopped));

        worker.processOnce();

        verify(vk, never()).call(any(), any(), eq("wall.delete"), anyMap());
        assertThat(finding.getStatus()).isEqualTo("delete_queued");
        assertThat(stopped.getStatus()).isEqualTo("pending");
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
        stubQueuedDeletes(finding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(1));

        worker.processOnce();

        ArgumentCaptor<java.util.Map<String, String>> params = ArgumentCaptor.forClass(java.util.Map.class);
        verify(vk).call(eq("token"), eq("rate"), eq("wall.delete"), params.capture());
        assertThat(params.getValue()).containsEntry("owner_id", "-123").containsEntry("post_id", "10");
        assertThat(finding.getStatus()).isEqualTo("deleted");
    }

    @Test
    void deletesQueuedFindingWithNegativeCommunityOwnerId() {
        WallAuditFindingEntity finding = queuedFinding(123L, 44L);
        stubQueuedDeletes(finding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(1));

        worker.processOnce();

        ArgumentCaptor<java.util.Map<String, String>> params = ArgumentCaptor.forClass(java.util.Map.class);
        verify(vk).call(eq("token"), eq("rate"), eq("wall.delete"), params.capture());
        assertThat(params.getValue()).containsEntry("owner_id", "-123").containsEntry("post_id", "44");
        assertThat(finding.getStatus()).isEqualTo("deleted");
    }

    @Test
    void marksFindingFailedWhenVkDeleteIsNotConfirmed() {
        WallAuditFindingEntity finding = queuedFinding(-123L, 10L);
        stubQueuedDeletes(finding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(job.getWorkspaceId()))
                .thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(0));

        worker.processOnce();

        assertThat(finding.getStatus()).isEqualTo("delete_failed");
        assertThat(finding.getDeleteErrorMessage()).contains("VK не подтвердил удаление поста");
        assertThat(job.getErrorCode()).isEqualTo("wall_delete_failed");
        assertThat(job.getErrorMessage()).contains("Не удалось удалить пост во ВКонтакте");
    }

    @Test
    void marksFindingFailedWhenVkDeleteReturnsError() {
        WallAuditFindingEntity finding = queuedFinding(-123L, 10L);
        stubQueuedDeletes(finding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(job.getWorkspaceId()))
                .thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenThrow(new VkToolsVkException(100, "wall.delete", "Invalid post_id"));

        worker.processOnce();

        assertThat(finding.getStatus()).isEqualTo("delete_failed");
        assertThat(finding.getDeleteErrorCode()).isEqualTo(100);
        assertThat(finding.getDeleteErrorMessage()).isEqualTo("Пост не найден во ВКонтакте");
        assertThat(job.getErrorMessage())
                .isEqualTo("Не удалось удалить пост во ВКонтакте: Пост не найден во ВКонтакте");
    }

    @Test
    void deletesEachQueuedFindingThroughVkWallDelete() {
        WallAuditFindingEntity first = queuedFinding(-123L, 10L);
        WallAuditFindingEntity secondFinding = queuedFinding(-123L, 11L);
        secondFinding.setId(UUID.fromString("019a0000-4444-7000-8000-000000000002"));
        stubQueuedDeletes(first, secondFinding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(1));

        worker.processOnce();
        worker.processOnce();

        ArgumentCaptor<java.util.Map<String, String>> params = ArgumentCaptor.forClass(java.util.Map.class);
        verify(vk, times(2)).call(eq("token"), eq("rate"), eq("wall.delete"), params.capture());
        assertThat(params.getAllValues()).extracting(map -> map.get("post_id")).containsExactly("10", "11");
        assertThat(first.getStatus()).isEqualTo("deleted");
        assertThat(secondFinding.getStatus()).isEqualTo("deleted");
    }

    @Test
    void marksBulkFindingFailedWhenVkDeleteFails() {
        WallAuditFindingEntity first = queuedFinding(-123L, 10L);
        WallAuditFindingEntity secondFinding = queuedFinding(-123L, 11L);
        secondFinding.setId(UUID.fromString("019a0000-4444-7000-8000-000000000002"));
        stubQueuedDeletes(first, secondFinding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(job.getWorkspaceId()))
                .thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(1))
                .thenThrow(new VkToolsVkException(15, "wall.delete", "Access denied"));

        worker.processOnce();
        worker.processOnce();

        assertThat(first.getStatus()).isEqualTo("deleted");
        assertThat(secondFinding.getStatus()).isEqualTo("delete_failed");
        assertThat(secondFinding.getDeleteErrorCode()).isEqualTo(15);
        assertThat(secondFinding.getDeleteErrorMessage()).isEqualTo("Недостаточно прав для удаления поста");
        assertThat(job.getErrorMessage())
                .isEqualTo("Не удалось удалить пост во ВКонтакте: Недостаточно прав для удаления поста");
    }

    @Test
    void retriesTooManyRequestsThenMarksFailed() {
        WallAuditFindingEntity finding = queuedFinding(-123L, 10L);
        stubQueuedDeletes(finding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(job.getWorkspaceId()))
                .thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenThrow(new VkToolsVkException(6, "wall.delete", "Too many requests per second"));

        worker.processOnce();

        verify(vk, times(3)).call(eq("token"), eq("rate"), eq("wall.delete"), anyMap());
        assertThat(finding.getStatus()).isEqualTo("delete_failed");
        assertThat(finding.getDeleteErrorCode()).isEqualTo(6);
        assertThat(finding.getDeleteErrorMessage()).isEqualTo("VK ограничил частоту запросов");
    }

    @Test
    void floodControlStopsRemainingQueuedDeletes() {
        WallAuditFindingEntity first = queuedFinding(-123L, 10L);
        WallAuditFindingEntity secondFinding = queuedFinding(-123L, 11L);
        secondFinding.setId(UUID.fromString("019a0000-4444-7000-8000-000000000002"));
        WallAuditFindingEntity third = queuedFinding(-123L, 12L);
        third.setId(UUID.fromString("019a0000-4444-7000-8000-000000000003"));
        stubQueuedDeletes(first, secondFinding, third);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(job.getWorkspaceId()))
                .thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(1))
                .thenThrow(new VkToolsVkException(9, "wall.delete", "Flood control"));

        worker.processOnce();
        worker.processOnce();

        verify(vk, times(2)).call(eq("token"), eq("rate"), eq("wall.delete"), anyMap());
        assertThat(first.getStatus()).isEqualTo("deleted");
        assertThat(secondFinding.getStatus()).isEqualTo("delete_failed");
        assertThat(secondFinding.getDeleteErrorCode()).isEqualTo(9);
        assertThat(third.getStatus()).isEqualTo("delete_failed");
        assertThat(third.getDeleteErrorMessage()).isEqualTo("Сработал flood-контроль VK");
    }

    @Test
    void pacesConsecutiveWallDeleteCalls() {
        WallAuditFindingEntity first = queuedFinding(-123L, 10L);
        WallAuditFindingEntity secondFinding = queuedFinding(-123L, 11L);
        secondFinding.setId(UUID.fromString("019a0000-4444-7000-8000-000000000002"));
        ArrayList<Long> sleeps = new ArrayList<>();
        worker.useSleeper(sleeps::add);
        stubQueuedDeletes(first, secondFinding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(1));

        worker.processOnce();
        worker.processOnce();

        assertThat(sleeps).isNotEmpty();
        assertThat(sleeps.get(sleeps.size() - 1)).isGreaterThan(0);
        assertThat(first.getStatus()).isEqualTo("deleted");
        assertThat(secondFinding.getStatus()).isEqualTo("deleted");
    }

    @Test
    void retriesCommunityTokenWhenUserTokenCannotDelete() {
        WallAuditFindingEntity finding = queuedFinding(-123L, 10L);
        stubQueuedDeletes(finding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("user-token", "rate", UUID.randomUUID()));
        when(tokens.communityToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("group-token", "vk-group", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("user-token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenThrow(new VkToolsVkException(15, "wall.delete", "Access denied"));
        when(vk.call(eq("group-token"), eq("vk-group"), eq("wall.delete"), anyMap()))
                .thenReturn(mapper.getNodeFactory().numberNode(1));

        worker.processOnce();

        verify(vk).call(eq("group-token"), eq("vk-group"), eq("wall.delete"), anyMap());
        assertThat(finding.getStatus()).isEqualTo("deleted");
    }

    @Test
    void accessDeniedMovesFindingOutOfDeletingImmediately() {
        WallAuditFindingEntity finding = queuedFinding(-123L, 10L);
        stubQueuedDeletes(finding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(job.getWorkspaceId()))
                .thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenThrow(new VkToolsVkException(15, "wall.delete", "Access denied"));

        worker.processOnce();

        assertThat(finding.getStatus()).isEqualTo("delete_failed");
        assertThat(finding.getDeleteErrorCode()).isEqualTo(15);
        assertThat(finding.getDeleteErrorMessage()).isEqualTo("Недостаточно прав для удаления поста");
        assertThat(job.getErrorMessage())
                .isEqualTo("Не удалось удалить пост во ВКонтакте: Недостаточно прав для удаления поста");
    }

    @Test
    void connectionLossFailsQueuedDeletesInsteadOfLeavingThemDeleting() {
        WallAuditFindingEntity first = queuedFinding(-123L, 10L);
        WallAuditFindingEntity secondFinding = queuedFinding(-123L, 11L);
        secondFinding.setId(UUID.fromString("019a0000-4444-7000-8000-000000000002"));
        stubQueuedDeletes(first, secondFinding);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(job.getWorkspaceId()))
                .thenReturn(List.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(vk.call(eq("token"), eq("rate"), eq("wall.delete"), anyMap()))
                .thenThrow(new VkToolsVkException(null, "wall.delete", "Сеть VK недоступна"));

        worker.processOnce();

        assertThat(first.getStatus()).isEqualTo("delete_failed");
        assertThat(secondFinding.getStatus()).isEqualTo("delete_failed");
        assertThat(first.getDeleteErrorMessage()).contains("Связь с VK прервалась");
        assertThat(job.getStatus()).isEqualTo("paused");
    }

    @Test
    void deletesDifferentWorkspacesInParallelAndIsolatesRateLimits() throws Exception {
        ChannelEntity otherChannel = channel("019a0000-1111-7000-8000-000000000009", "999", "Другое");
        WallAuditFindingEntity blocked = queuedFinding(-123L, 10L);
        WallAuditFindingEntity other = queuedFinding(-999L, 20L);
        other.setId(UUID.fromString("019a0000-4444-7000-8000-000000000009"));
        other.setWorkspaceId(UUID.fromString("019a0000-3333-7000-8000-000000000009"));
        other.setChannelId(otherChannel.getId());
        WallAuditFindingEntity otherRemaining = queuedFinding(-999L, 21L);
        otherRemaining.setId(UUID.fromString("019a0000-4444-7000-8000-000000000010"));
        otherRemaining.setWorkspaceId(other.getWorkspaceId());
        otherRemaining.setChannelId(otherChannel.getId());
        stubQueuedDeletes(blocked, other, otherRemaining);
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(channelRepository.findByIdAndDeletedAtIsNull(otherChannel.getId())).thenReturn(Optional.of(otherChannel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token-a", "rate-a", UUID.randomUUID()));
        when(tokens.requireChannelToken(otherChannel))
                .thenReturn(new VkToolsTokenResolver.Token("token-b", "rate-b", UUID.randomUUID()));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        WallAuditJobEntity otherJob = job(
                "019a0000-2222-7000-8000-000000000009", other.getWorkspaceId().toString(), otherChannel);
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(other.getWorkspaceId()))
                .thenReturn(List.of(otherJob));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        CountDownLatch blockedStarted = new CountDownLatch(1);
        CountDownLatch releaseBlocked = new CountDownLatch(1);
        when(vk.call(eq("token-a"), eq("rate-a"), eq("wall.delete"), anyMap())).thenAnswer(invocation -> {
            blockedStarted.countDown();
            if (!releaseBlocked.await(3, TimeUnit.SECONDS)) {
                throw new IllegalStateException("blocked delete was not released");
            }
            return mapper.getNodeFactory().numberNode(1);
        });
        when(vk.call(eq("token-b"), eq("rate-b"), eq("wall.delete"), anyMap()))
                .thenThrow(new VkToolsVkException(9, "wall.delete", "Flood control"));

        Thread runner = new Thread(() -> worker.processDeletes(true));
        runner.start();
        assertThat(blockedStarted.await(2, TimeUnit.SECONDS)).isTrue();
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline && !"delete_failed".equals(other.getStatus())) {
            Thread.sleep(20);
        }
        assertThat(other.getStatus()).isEqualTo("delete_failed");
        assertThat(otherRemaining.getStatus()).isEqualTo("delete_failed");
        assertThat(blocked.getStatus()).isEqualTo("delete_queued");
        releaseBlocked.countDown();
        runner.join(3000);

        assertThat(blocked.getStatus()).isEqualTo("deleted");
        verify(vk, times(1)).call(eq("token-b"), eq("rate-b"), eq("wall.delete"), anyMap());
    }

    private void stubQueuedDeletes(WallAuditFindingEntity... findings) {
        List<WallAuditFindingEntity> queue = new ArrayList<>(List.of(findings));
        for (WallAuditFindingEntity finding : findings) {
            lenient().when(findingRepository.findById(finding.getId())).thenReturn(Optional.of(finding));
        }
        lenient()
                .when(findingRepository.findDistinctWorkspaceIdsByStatus(any()))
                .thenAnswer(invocation -> {
                    String status = invocation.getArgument(0);
                    return queue.stream()
                            .filter(item -> status.equals(item.getStatus()))
                            .map(WallAuditFindingEntity::getWorkspaceId)
                            .distinct()
                            .toList();
                });
        lenient()
                .when(findingRepository.findFirstByWorkspaceIdAndStatusOrderByUpdatedAtAsc(any(), any()))
                .thenAnswer(invocation -> {
                    UUID workspaceId = invocation.getArgument(0);
                    String status = invocation.getArgument(1);
                    return queue.stream()
                            .filter(item ->
                                    workspaceId.equals(item.getWorkspaceId()) && status.equals(item.getStatus()))
                            .findFirst();
                });
        lenient()
                .when(findingRepository.findByWorkspaceIdAndStatus(any(), any()))
                .thenAnswer(invocation -> {
                    UUID workspaceId = invocation.getArgument(0);
                    String status = invocation.getArgument(1);
                    return queue.stream()
                            .filter(item ->
                                    workspaceId.equals(item.getWorkspaceId()) && status.equals(item.getStatus()))
                            .toList();
                });
    }

    private WallAuditFindingEntity queuedFinding(long ownerId, long postId) {
        WallAuditFindingEntity finding = new WallAuditFindingEntity();
        finding.setId(UUID.fromString("019a0000-4444-7000-8000-000000000001"));
        finding.setWorkspaceId(job.getWorkspaceId());
        finding.setChannelId(channel.getId());
        finding.setOwnerId(ownerId);
        finding.setPostId(postId);
        finding.setStatus("delete_queued");
        return finding;
    }

    private void stubScanLookups(WallAuditJobEntity scanJob, ChannelEntity scanChannel, String token, String rateKey) {
        when(jobRepository.findById(scanJob.getId())).thenReturn(Optional.of(scanJob));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(scanChannel.getId())).thenReturn(Optional.of(scanChannel));
        when(tokens.requireChannelToken(scanChannel))
                .thenReturn(new VkToolsTokenResolver.Token(token, rateKey, UUID.randomUUID()));
    }

    private WallAuditJobEntity job(String id, String workspaceId, ChannelEntity scanChannel) {
        WallAuditJobEntity entity = new WallAuditJobEntity();
        entity.setId(UUID.fromString(id));
        entity.setWorkspaceId(UUID.fromString(workspaceId));
        entity.setStatus("queued");
        entity.setChannelIds(List.of(scanChannel.getId().toString()));
        entity.setTriggerWords(List.of("займ"));
        entity.setSearchAds(true);
        entity.setDailyLimit(100);
        entity.setCommunitiesTotal(1);
        entity.setPostedFrom(LocalDate.now(ZoneOffset.UTC).minusYears(1));
        entity.setUpdatedAt(Instant.parse("2026-12-01T00:00:00Z"));
        return entity;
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
