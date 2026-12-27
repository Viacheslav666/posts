package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import org.springframework.data.domain.Pageable;
import ru.posts.api.web.dto.tools.WallAuditDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.WallAuditFindingEntity;
import ru.posts.persistence.entity.WallAuditJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.WallAuditFindingRepository;
import ru.posts.persistence.repository.WallAuditGroupProgressRepository;
import ru.posts.persistence.repository.WallAuditJobRepository;

@ExtendWith(MockitoExtension.class)
class WallAuditServiceTest {

    @Mock
    WorkspaceAccessService access;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    WallAuditJobRepository jobRepository;

    @Mock
    WallAuditFindingRepository findingRepository;

    @Mock
    WallAuditGroupProgressRepository progressRepository;

    private WallAuditService service;
    private UUID workspaceId;
    private UUID userId;
    private ChannelEntity channel;

    @BeforeEach
    void setUp() {
        service = new WallAuditService(access, channelRepository, jobRepository, findingRepository, progressRepository);
        workspaceId = UUID.fromString("019a0000-3333-7000-8000-000000000001");
        userId = UUID.fromString("019a0000-4444-7000-8000-000000000001");
        channel = new ChannelEntity();
        channel.setId(UUID.fromString("019a0000-1111-7000-8000-000000000001"));
        channel.setNetwork("vk");
        channel.setType("group");
    }

    @Test
    void saveSettingsPersistsTriggersAndPrunesStalePendingFindings() {
        WallAuditJobEntity job = pausedJob(List.of("кредит", "от"));
        WallAuditFindingEntity stale =
                finding("Кредит наличными", "кредит", false, Instant.parse("2026-12-01T00:00:00Z"));
        WallAuditFindingEntity kept = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        WallAuditFindingEntity bareOt = finding("Цена от партнёра", "от", false, Instant.parse("2026-12-03T00:00:00Z"));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(List.of(channel));
        when(findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(List.of(stale, kept, bareOt));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(1L);

        WallAuditDtos.Job saved = service.saveSettings(
                userId,
                workspaceId,
                new WallAuditDtos.StartRequest("all", List.of(), "займ", false, 200, "2026-06-01"));

        assertThat(saved.triggerWords()).containsExactly("займ");
        assertThat(saved.searchAds()).isFalse();
        assertThat(saved.dailyLimit()).isEqualTo(200);
        assertThat(saved.postedFrom()).isEqualTo("2026-06-01");
        verify(findingRepository).delete(stale);
        verify(findingRepository).delete(bareOt);
        verify(findingRepository, never()).delete(kept);
    }

    @Test
    void startOnPausedJobAppliesNewSettingsBeforeResume() {
        WallAuditJobEntity job = pausedJob(List.of("кредит"));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(List.of(channel));
        when(findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(List.of());
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(0L);
        when(progressRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of());

        WallAuditDtos.Job resumed = service.start(
                userId,
                workspaceId,
                new WallAuditDtos.StartRequest("all", List.of(), "займ\nставки", true, 500, "2026-01-15"));

        assertThat(resumed.status()).isEqualTo("queued");
        assertThat(job.getTriggerWords()).containsExactly("займ", "ставки");
        assertThat(job.isSearchAds()).isTrue();
        assertThat(job.getDailyLimit()).isEqualTo(500);
        assertThat(job.getPostedFrom()).isEqualTo(LocalDate.parse("2026-01-15"));
    }

    @Test
    void findingsUsesRequestedPageSizeAndOffset() {
        when(findingRepository.search(eq(workspaceId), eq("pending"), any(), any(), any()))
                .thenReturn(List.of());
        when(findingRepository.countSearch(eq(workspaceId), eq("pending"), any(), any()))
                .thenReturn(80L);
        when(findingRepository.postedAtForStatus(workspaceId, "pending")).thenReturn(List.of());

        WallAuditDtos.FindingList page = service.findings(userId, workspaceId, "all", "newest", 25, 50);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(findingRepository).search(eq(workspaceId), eq("pending"), any(), any(), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(25);
        assertThat(page.total()).isEqualTo(80L);
    }

    @Test
    void groupsBecomeUncheckedWhenStartDateMovesEarlier() {
        WallAuditJobEntity job = pausedJob(List.of("займ"));
        job.setPostedFrom(LocalDate.parse("2024-01-01"));
        ru.posts.persistence.entity.WallAuditGroupProgressEntity progress =
                new ru.posts.persistence.entity.WallAuditGroupProgressEntity();
        progress.setChannelId(channel.getId());
        progress.setCheckedUntil(LocalDate.parse("2024-01-01"));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(List.of(channel));
        when(progressRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of(progress));

        WallAuditDtos.GroupList checked = service.groups(userId, workspaceId, null, "all", 25, 0);
        assertThat(checked.items()).hasSize(1);
        assertThat(checked.items().get(0).status()).isEqualTo("checked");

        job.setPostedFrom(LocalDate.parse("2023-05-01"));
        WallAuditDtos.GroupList unchecked = service.groups(userId, workspaceId, null, "all", 25, 0);
        assertThat(unchecked.items().get(0).status()).isEqualTo("unchecked");
        assertThat(unchecked.uncheckedChannelIds()).containsExactly(channel.getId());
    }

    @Test
    void clearResultsDeletesFindingsWithoutTouchingChannels() {
        WallAuditJobEntity job = pausedJob(List.of("займ"));
        WallAuditFindingEntity finding = finding("займ", "займ", false, Instant.parse("2026-12-01T00:00:00Z"));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(findingRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of(finding));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(0L);

        WallAuditDtos.ActionResponse cleared =
                service.clearResults(userId, workspaceId, new WallAuditDtos.ConfirmRequest(true));

        assertThat(cleared.updated()).isEqualTo(1);
        verify(findingRepository).deleteByWorkspaceId(workspaceId);
        verify(progressRepository).deleteByWorkspaceId(workspaceId);
        verify(channelRepository, never()).save(any());
    }

    @Test
    void queueDeleteMarksSelectedFindingsWithoutTouchingAdsWhenSkipped() {
        WallAuditFindingEntity regular = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        WallAuditFindingEntity ad =
                finding("Партнёрский erid: 2Vtz", null, true, Instant.parse("2026-12-03T00:00:00Z"));
        when(findingRepository.findByWorkspaceIdAndIdIn(eq(workspaceId), any())).thenReturn(List.of(regular, ad));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.queueDelete(
                userId,
                workspaceId,
                new WallAuditDtos.FindingIdsRequest(List.of(regular.getId(), ad.getId()), true, true, false));

        assertThat(response.updated()).isEqualTo(1);
        assertThat(regular.getStatus()).isEqualTo("delete_queued");
        assertThat(ad.getStatus()).isEqualTo("pending");
    }

    @Test
    void queueDeleteMarksEverySelectedFindingForVkRemoval() {
        WallAuditFindingEntity first = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        WallAuditFindingEntity second = finding("Ещё займ", "займ", false, Instant.parse("2026-12-03T00:00:00Z"));
        when(findingRepository.findByWorkspaceIdAndIdIn(eq(workspaceId), any())).thenReturn(List.of(first, second));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.queueDelete(
                userId,
                workspaceId,
                new WallAuditDtos.FindingIdsRequest(List.of(first.getId(), second.getId()), true, false, false));

        assertThat(response.updated()).isEqualTo(2);
        assertThat(first.getStatus()).isEqualTo("delete_queued");
        assertThat(second.getStatus()).isEqualTo("delete_queued");
    }

    @Test
    void clearTableHidesNonAdFindingsAndKeepsAds() {
        WallAuditFindingEntity regular = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        WallAuditFindingEntity ad = finding("Партнёрский материал", null, true, Instant.parse("2026-12-03T00:00:00Z"));
        WallAuditFindingEntity eridOnly = finding("Маркировка", null, false, Instant.parse("2026-12-04T00:00:00Z"));
        eridOnly.setErid("2VtzqwTest");
        when(findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(List.of(regular, ad, eridOnly));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.clearTable(userId, workspaceId);

        assertThat(response.updated()).isEqualTo(1);
        assertThat(regular.getStatus()).isEqualTo("hidden");
        assertThat(ad.getStatus()).isEqualTo("pending");
        assertThat(eridOnly.getStatus()).isEqualTo("pending");
        verify(findingRepository).save(regular);
        verify(findingRepository, never()).save(ad);
        verify(findingRepository, never()).save(eridOnly);
    }

    private WallAuditJobEntity pausedJob(List<String> words) {
        WallAuditJobEntity job = new WallAuditJobEntity();
        job.setId(UUID.fromString("019a0000-2222-7000-8000-000000000001"));
        job.setWorkspaceId(workspaceId);
        job.setCreatedBy(userId);
        job.setStatus("paused");
        job.setScope("all");
        job.setChannelIds(List.of(channel.getId().toString()));
        job.setTriggerWords(words);
        job.setSearchAds(false);
        job.setDailyLimit(100);
        job.setPostedFrom(LocalDate.now(ZoneOffset.UTC).minusYears(1));
        job.setCommunitiesTotal(1);
        return job;
    }

    private WallAuditFindingEntity finding(String text, String trigger, boolean ad, Instant postedAt) {
        WallAuditFindingEntity finding = new WallAuditFindingEntity();
        finding.setId(UUID.randomUUID());
        finding.setWorkspaceId(workspaceId);
        finding.setPostText(text);
        finding.setTriggerWord(trigger);
        finding.setAd(ad);
        finding.setPostedAt(postedAt);
        finding.setStatus("pending");
        return finding;
    }
}
