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
import java.util.ArrayList;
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
        when(findingRepository.searchStatuses(
                        eq(workspaceId), eq(WallAuditService.TABLE_STATUSES), any(), any(), any()))
                .thenReturn(List.of());
        when(findingRepository.countSearchStatuses(eq(workspaceId), eq(WallAuditService.TABLE_STATUSES), any(), any()))
                .thenReturn(80L);
        when(findingRepository.postedAtForStatuses(workspaceId, WallAuditService.TABLE_STATUSES))
                .thenReturn(List.of());

        WallAuditDtos.FindingList page = service.findings(userId, workspaceId, "all", "newest", 25, 50, "all");

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(findingRepository)
                .searchStatuses(eq(workspaceId), eq(WallAuditService.TABLE_STATUSES), any(), any(), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(25);
        assertThat(page.total()).isEqualTo(80L);
    }

    @Test
    void groupsAndUncheckedSelectionAreNotCappedAtOneThousand() {
        List<ChannelEntity> channels = vkChannels(1200);
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(channels);
        when(progressRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of());

        WallAuditDtos.GroupList page = service.groups(userId, workspaceId, null, "all", 25, 0);

        assertThat(page.total()).isEqualTo(1200);
        assertThat(page.items()).hasSize(25);
        assertThat(page.uncheckedChannelIds()).hasSize(1200);
    }

    @Test
    void runningScanKeepsProgressTotalAlignedWithFrozenRobotList() {
        List<ChannelEntity> channels = vkChannels(5);
        WallAuditJobEntity job = pausedJob(List.of("займ"));
        job.setStatus("running");
        job.setChannelIds(channels.subList(0, 3).stream()
                .map(row -> row.getId().toString())
                .toList());
        job.setCommunitiesTotal(3);
        job.setCommunitiesChecked(1);
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(channels);
        when(progressRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of());
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(0L);

        WallAuditDtos.GroupList groups = service.groups(userId, workspaceId, null, "all", 25, 0);
        WallAuditDtos.CurrentResponse current = service.current(userId, workspaceId);

        assertThat(groups.total()).isEqualTo(3);
        assertThat(current.job().communitiesTotal()).isEqualTo(3);
        assertThat(current.job().communitiesRemaining()).isEqualTo(2);
    }

    @Test
    void pausedScanKeepsFrozenRobotListWhenNewCommunitiesAppear() {
        List<ChannelEntity> channels = vkChannels(5);
        WallAuditJobEntity job = pausedJob(List.of("займ"));
        job.setChannelIds(channels.subList(0, 3).stream()
                .map(row -> row.getId().toString())
                .toList());
        job.setCommunitiesTotal(3);
        job.setCommunitiesChecked(1);
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(channels);
        when(progressRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of());
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(0L);

        WallAuditDtos.GroupList groups = service.groups(userId, workspaceId, null, "all", 25, 0);
        WallAuditDtos.CurrentResponse current = service.current(userId, workspaceId);

        assertThat(groups.total()).isEqualTo(3);
        assertThat(current.job().communitiesTotal()).isEqualTo(3);
        assertThat(current.job().communitiesRemaining()).isEqualTo(2);
    }

    @Test
    void subsetRunProgressUsesSelectedCountWithoutCappingTheRobotList() {
        List<ChannelEntity> channels = vkChannels(5);
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(channels);
        when(findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(List.of());
        when(progressRepository.findByWorkspaceIdAndChannelIdIn(eq(workspaceId), any()))
                .thenReturn(List.of());
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(0L);

        List<UUID> selected =
                channels.subList(0, 3).stream().map(ChannelEntity::getId).toList();
        WallAuditDtos.Job started = service.start(
                userId,
                workspaceId,
                new WallAuditDtos.StartRequest("all", List.of(), "займ", false, 100, "2026-01-01", null, selected));

        assertThat(started.communitiesTotal()).isEqualTo(3);
        assertThat(started.runChannelIds()).hasSize(3);
        assertThat(started.channelIds()).hasSize(5);
    }

    @Test
    void startUsesEveryConnectedCommunityWithoutAThousandCap() {
        List<ChannelEntity> channels = vkChannels(1200);
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(channels);
        when(findingRepository.findByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(List.of());
        when(progressRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of());
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(0L);

        WallAuditDtos.Job started = service.start(
                userId,
                workspaceId,
                new WallAuditDtos.StartRequest("all", List.of(), "займ", false, 100, "2026-01-01"));

        assertThat(started.communitiesTotal()).isEqualTo(1200);
        assertThat(started.channelIds()).hasSize(1200);
    }

    @Test
    void findingsAllowsPageSizeUpToOneThousand() {
        when(findingRepository.searchStatuses(
                        eq(workspaceId), eq(WallAuditService.TABLE_STATUSES), any(), any(), any()))
                .thenReturn(List.of());
        when(findingRepository.countSearchStatuses(eq(workspaceId), eq(WallAuditService.TABLE_STATUSES), any(), any()))
                .thenReturn(1500L);
        when(findingRepository.postedAtForStatuses(workspaceId, WallAuditService.TABLE_STATUSES))
                .thenReturn(List.of());

        service.findings(userId, workspaceId, "all", "newest", 1000, 0, "all");
        service.findings(userId, workspaceId, "all", "newest", 1500, 0, "all");

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(findingRepository, org.mockito.Mockito.times(2))
                .searchStatuses(eq(workspaceId), eq(WallAuditService.TABLE_STATUSES), any(), any(), pageable.capture());
        assertThat(pageable.getAllValues().get(0).getPageSize()).isEqualTo(1000);
        assertThat(pageable.getAllValues().get(1).getPageSize()).isEqualTo(1000);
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
        WallAuditFindingEntity queued = finding("займ в очереди", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        queued.setStatus("delete_queued");
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(findingRepository.findByWorkspaceId(workspaceId)).thenReturn(List.of(finding, queued));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(findingRepository.countByWorkspaceIdAndStatus(workspaceId, "pending"))
                .thenReturn(0L);

        WallAuditDtos.ActionResponse cleared =
                service.clearResults(userId, workspaceId, new WallAuditDtos.ConfirmRequest(true));

        assertThat(cleared.updated()).isEqualTo(2);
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
    void queueDeleteRetriesFailedRowsAndSkipsAlreadyDeleted() {
        WallAuditFindingEntity failed = finding("Ещё займ", "займ", false, Instant.parse("2026-12-03T00:00:00Z"));
        failed.setStatus("delete_failed");
        failed.setDeleteErrorCode(15);
        failed.setDeleteErrorMessage("Недостаточно прав для удаления поста");
        WallAuditFindingEntity deleted = finding("Старый займ", "займ", false, Instant.parse("2026-12-04T00:00:00Z"));
        deleted.setStatus("deleted");
        when(findingRepository.findByWorkspaceIdAndIdIn(eq(workspaceId), any())).thenReturn(List.of(failed, deleted));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.queueDelete(
                userId,
                workspaceId,
                new WallAuditDtos.FindingIdsRequest(List.of(failed.getId(), deleted.getId()), true, false, false));

        assertThat(response.updated()).isEqualTo(1);
        assertThat(failed.getStatus()).isEqualTo("delete_queued");
        assertThat(failed.getDeleteErrorCode()).isNull();
        assertThat(failed.getDeleteErrorMessage()).isNull();
        assertThat(deleted.getStatus()).isEqualTo("deleted");
    }

    @Test
    void hideRemovesSelectedRowsInAnyTableStatusIncludingDeleting() {
        WallAuditFindingEntity pending = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        WallAuditFindingEntity queued = finding("Займ в очереди", "займ", false, Instant.parse("2026-12-03T00:00:00Z"));
        queued.setStatus("delete_queued");
        WallAuditFindingEntity failed = finding("Ещё займ", "займ", false, Instant.parse("2026-12-04T00:00:00Z"));
        failed.setStatus("delete_failed");
        WallAuditFindingEntity deleted = finding("Старый займ", "займ", false, Instant.parse("2026-12-05T00:00:00Z"));
        deleted.setStatus("deleted");
        WallAuditFindingEntity deleting =
                finding("Займ удаляется", "займ", false, Instant.parse("2026-12-06T00:00:00Z"));
        deleting.setStatus("deleting");
        when(findingRepository.findByWorkspaceIdAndIdIn(eq(workspaceId), any()))
                .thenReturn(List.of(pending, queued, failed, deleted, deleting));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.hide(
                userId,
                workspaceId,
                new WallAuditDtos.FindingIdsRequest(
                        List.of(pending.getId(), queued.getId(), failed.getId(), deleted.getId(), deleting.getId()),
                        false,
                        false,
                        false));

        assertThat(response.updated()).isEqualTo(5);
        assertThat(pending.getStatus()).isEqualTo("hidden");
        assertThat(queued.getStatus()).isEqualTo("hidden");
        assertThat(failed.getStatus()).isEqualTo("hidden");
        assertThat(deleted.getStatus()).isEqualTo("hidden");
        assertThat(deleting.getStatus()).isEqualTo("hidden");
    }

    @Test
    void stopDeletionsReturnsQueuedRowsToPendingAndClearsJobFlags() {
        WallAuditFindingEntity queued = finding("Займ в очереди", "займ", false, Instant.parse("2026-12-07T00:00:00Z"));
        queued.setStatus("delete_queued");
        WallAuditFindingEntity deleting =
                finding("Займ удаляется", "займ", false, Instant.parse("2026-12-08T00:00:00Z"));
        deleting.setStatus("deleting");
        WallAuditFindingEntity pending = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        WallAuditJobEntity job = pausedJob(List.of("займ"));
        job.setDeleteRequested(true);
        job.setDeleteFindingIds(
                List.of(queued.getId().toString(), deleting.getId().toString()));
        when(findingRepository.findByWorkspaceIdAndStatusIn(workspaceId, WallAuditService.QUEUED_DELETE_STATUSES))
                .thenReturn(List.of(queued, deleting));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WallAuditDtos.ActionResponse response = service.stopDeletions(userId, workspaceId);

        assertThat(response.updated()).isEqualTo(2);
        assertThat(queued.getStatus()).isEqualTo("pending");
        assertThat(deleting.getStatus()).isEqualTo("pending");
        assertThat(pending.getStatus()).isEqualTo("pending");
        assertThat(job.isDeleteRequested()).isFalse();
        assertThat(job.getDeleteFindingIds()).isEmpty();
        verify(findingRepository).save(queued);
        verify(findingRepository).save(deleting);
        verify(findingRepository, never()).save(pending);
        verify(jobRepository).save(job);
    }

    @Test
    void hideDeletedRemovesOnlyRowsAlreadyDeletedFromVk() {
        WallAuditFindingEntity deleted = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        deleted.setStatus("deleted");
        when(findingRepository.findByWorkspaceIdAndStatus(workspaceId, "deleted"))
                .thenReturn(List.of(deleted));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.hideDeleted(userId, workspaceId);

        assertThat(response.updated()).isEqualTo(1);
        assertThat(deleted.getStatus()).isEqualTo("hidden");
        verify(findingRepository).save(deleted);
    }

    @Test
    void clearTableHidesNonAdFindingsAndKeepsAds() {
        WallAuditFindingEntity regular = finding("Быстрый займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
        WallAuditFindingEntity ad = finding("Партнёрский материал", null, true, Instant.parse("2026-12-03T00:00:00Z"));
        WallAuditFindingEntity eridOnly = finding("Маркировка", null, false, Instant.parse("2026-12-04T00:00:00Z"));
        eridOnly.setErid("2VtzqwTest");
        WallAuditFindingEntity failed = finding("Ещё займ", "займ", false, Instant.parse("2026-12-05T00:00:00Z"));
        failed.setStatus("delete_failed");
        WallAuditFindingEntity deleted = finding("Старый займ", "займ", false, Instant.parse("2026-12-06T00:00:00Z"));
        deleted.setStatus("deleted");
        WallAuditFindingEntity queued = finding("Займ в очереди", "займ", false, Instant.parse("2026-12-07T00:00:00Z"));
        queued.setStatus("delete_queued");
        when(findingRepository.findByWorkspaceIdAndStatusIn(workspaceId, WallAuditService.TABLE_STATUSES))
                .thenReturn(List.of(regular, ad, eridOnly, failed, deleted, queued));
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.clearTable(userId, workspaceId);

        assertThat(response.updated()).isEqualTo(4);
        assertThat(regular.getStatus()).isEqualTo("hidden");
        assertThat(failed.getStatus()).isEqualTo("hidden");
        assertThat(deleted.getStatus()).isEqualTo("hidden");
        assertThat(queued.getStatus()).isEqualTo("hidden");
        assertThat(ad.getStatus()).isEqualTo("pending");
        assertThat(eridOnly.getStatus()).isEqualTo("pending");
        verify(findingRepository).save(regular);
        verify(findingRepository).save(failed);
        verify(findingRepository).save(deleted);
        verify(findingRepository).save(queued);
        verify(findingRepository, never()).save(ad);
        verify(findingRepository, never()).save(eridOnly);
    }

    @Test
    void clearTableHidesEveryNonAdFindingBeyondOnePage() {
        List<WallAuditFindingEntity> rows = new ArrayList<>();
        List<String> statuses = WallAuditService.TABLE_STATUSES;
        for (int i = 0; i < 30; i++) {
            WallAuditFindingEntity row =
                    finding("Пост " + i + " займ", "займ", false, Instant.parse("2026-12-02T00:00:00Z"));
            row.setStatus(statuses.get(i % statuses.size()));
            rows.add(row);
        }
        WallAuditFindingEntity ad = finding("Партнёрский материал", null, true, Instant.parse("2026-12-03T00:00:00Z"));
        rows.add(ad);
        when(findingRepository.findByWorkspaceIdAndStatusIn(workspaceId, WallAuditService.TABLE_STATUSES))
                .thenReturn(rows);
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jobRepository.findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(eq(workspaceId), any()))
                .thenReturn(Optional.empty());
        when(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)).thenReturn(List.of());

        WallAuditDtos.ActionResponse response = service.clearTable(userId, workspaceId);

        assertThat(response.updated()).isEqualTo(30);
        assertThat(rows.stream().filter(item -> !item.isAd()).map(WallAuditFindingEntity::getStatus))
                .containsOnly("hidden");
        assertThat(ad.getStatus()).isEqualTo("pending");
        verify(findingRepository).findByWorkspaceIdAndStatusIn(workspaceId, WallAuditService.TABLE_STATUSES);
        verify(findingRepository, never()).searchStatuses(any(), any(), any(), any(), any());
        verify(findingRepository, never()).findByWorkspaceIdAndStatus(workspaceId, "pending");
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

    private List<ChannelEntity> vkChannels(int count) {
        List<ChannelEntity> channels = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ChannelEntity row = new ChannelEntity();
            row.setId(UUID.randomUUID());
            row.setNetwork("vk");
            row.setType("group");
            row.setTitle("Сообщество " + (i + 1));
            row.setExternalId(String.valueOf(i + 1));
            channels.add(row);
        }
        return channels;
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
