package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkToolJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkToolJobRepository;

@ExtendWith(MockitoExtension.class)
class VkToolsJobWorkerTest {

    @Mock
    VkToolJobRepository jobRepository;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    VkToolsTokenResolver tokens;

    @Mock
    VkToolsServiceImpl service;

    private VkToolsJobWorker worker;
    private VkToolJobEntity job;
    private ChannelEntity channel;
    private VkToolsTokenResolver.Token token;
    private List<VkToolsServiceImpl.ScanItem> items;

    @BeforeEach
    void setUp() {
        worker = new VkToolsJobWorker(jobRepository, channelRepository, tokens, service, new VkToolsProperties());
        UUID jobId = UUID.fromString("019a0000-0001-7000-8000-000000000001");
        UUID channelId = UUID.fromString("019a0000-0002-7000-8000-000000000002");
        job = new VkToolJobEntity();
        job.setId(jobId);
        job.setChannelId(channelId);
        job.setTool("wall_delete");
        job.setStatus("queued");
        job.setProcessedIds(new ArrayList<>());
        channel = new ChannelEntity();
        channel.setId(channelId);
        token = new VkToolsTokenResolver.Token("user-token", "acc", UUID.randomUUID());
        items = List.of(item("1"), item("2"), item("3"), item("4"));
        when(jobRepository.findById(jobId)).thenReturn(Optional.of(job));
        when(jobRepository.save(any(VkToolJobEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channelId)).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel)).thenReturn(token);
        when(service.scanForJob(job, channel, token)).thenReturn(items);
    }

    @Test
    void resumeContinuesFromPausedProgressWithoutRetryingProcessedItems() {
        AtomicInteger deletes = new AtomicInteger();
        doAnswer(invocation -> {
                    int n = deletes.incrementAndGet();
                    if (n == 3) {
                        throw new VkToolsVkException(VkToolsVkException.CAPTCHA_NEEDED, "wall.delete", "captcha");
                    }
                    return null;
                })
                .when(service)
                .deleteItem(eq("wall_delete"), eq(token), any());

        worker.run(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused_captcha");
        assertThat(job.getProcessedCount()).isEqualTo(2);
        assertThat(job.getDeletedCount()).isEqualTo(2);
        assertThat(job.getFailedCount()).isZero();
        assertThat(job.getProcessedIds()).containsExactly("1", "2");
        assertThat(job.getMatchedCount()).isEqualTo(4);

        job.setStatus("queued");
        job.setErrorCode(null);
        job.setErrorMessage(null);
        deletes.set(0);
        doAnswer(invocation -> null).when(service).deleteItem(eq("wall_delete"), eq(token), any());

        worker.run(job.getId());

        assertThat(job.getStatus()).isEqualTo("succeeded");
        assertThat(job.getProcessedCount()).isEqualTo(4);
        assertThat(job.getDeletedCount()).isEqualTo(4);
        assertThat(job.getFailedCount()).isZero();
        assertThat(job.getProcessedIds()).containsExactly("1", "2", "3", "4");
        assertThat(job.getMatchedCount()).isEqualTo(4);
        verify(service, times(1)).deleteItem(eq("wall_delete"), eq(token), eq(items.get(0)));
        verify(service, times(1)).deleteItem(eq("wall_delete"), eq(token), eq(items.get(1)));
        verify(service, times(2)).deleteItem(eq("wall_delete"), eq(token), eq(items.get(2)));
        verify(service, times(1)).deleteItem(eq("wall_delete"), eq(token), eq(items.get(3)));
        verify(service, never()).deleteItem(eq("wall_delete"), eq(token), eq(item("missing")));
    }

    @Test
    void resumeKeepsCountersWhenScanHitsRateLimit() {
        job.setStatus("queued");
        job.setMatchedCount(4);
        job.setProcessedCount(2);
        job.setDeletedCount(2);
        job.setFailedCount(0);
        job.setProcessedIds(List.of("1", "2"));
        when(service.scanForJob(job, channel, token))
                .thenThrow(new VkToolsVkException(VkToolsVkException.TOO_MANY_REQUESTS, "wall.get", "slow down"));

        worker.run(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused_rate_limit");
        assertThat(job.getProcessedCount()).isEqualTo(2);
        assertThat(job.getDeletedCount()).isEqualTo(2);
        assertThat(job.getFailedCount()).isZero();
        assertThat(job.getProcessedIds()).containsExactly("1", "2");
        verify(service, never()).deleteItem(any(), any(), any());
    }

    @Test
    void floodControlStopsTheLoopAndKeepsPartialProgress() {
        AtomicInteger deletes = new AtomicInteger();
        doAnswer(invocation -> {
                    int n = deletes.incrementAndGet();
                    if (n == 2) {
                        throw new VkToolsVkException(VkToolsVkException.FLOOD_CONTROL, "wall.delete", "flood");
                    }
                    return null;
                })
                .when(service)
                .deleteItem(eq("wall_delete"), eq(token), any());

        worker.run(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused_rate_limit");
        assertThat(job.getErrorCode()).isEqualTo("vk_flood_control");
        assertThat(job.getProcessedCount()).isEqualTo(1);
        assertThat(job.getDeletedCount()).isEqualTo(1);
        assertThat(job.getErrorMessage()).contains("Обработано: 1");
        assertThat(job.getErrorMessage()).contains("осталось: 3");
        assertThat(job.getErrorMessage()).contains("отступом 1");
        verify(service, times(2)).deleteItem(eq("wall_delete"), eq(token), any());
        verify(service, never()).deleteItem(eq("wall_delete"), eq(token), eq(items.get(2)));
        verify(service, never()).deleteItem(eq("wall_delete"), eq(token), eq(items.get(3)));
    }

    @Test
    void methodQuotaStopsWithoutHammeringVk() {
        doAnswer(invocation -> {
                    throw new VkToolsVkException(VkToolsVkException.RATE_LIMIT_REACHED, "wall.delete", "quota");
                })
                .when(service)
                .deleteItem(eq("wall_delete"), eq(token), any());

        worker.run(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused_rate_limit");
        assertThat(job.getErrorCode()).isEqualTo("vk_rate_limit_reached");
        assertThat(job.getProcessedCount()).isZero();
        assertThat(job.getErrorMessage()).contains("количественный лимит");
        verify(service, times(1)).deleteItem(eq("wall_delete"), eq(token), any());
    }

    private static VkToolsServiceImpl.ScanItem item(String id) {
        return new VkToolsServiceImpl.ScanItem(id, "Пост " + id, Instant.parse("2026-12-01T10:00:00Z"), Map.of());
    }
}
