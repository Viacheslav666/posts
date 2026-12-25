package ru.posts.grabber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.dispatch.GrabberAttemptGuard;
import ru.posts.grabber.dispatch.GrabberAttemptLostException;
import ru.posts.grabber.fetch.GrabberSourceStatus;
import ru.posts.grabber.fetch.RssFetcher;
import ru.posts.grabber.fetch.SourceCandidate;
import ru.posts.grabber.fetch.VkSourceSync;
import ru.posts.grabber.fetch.VkWallFetcher;
import ru.posts.grabber.fetch.WebsiteFetcher;
import ru.posts.grabber.notify.GrabberSettingReporter;
import ru.posts.grabber.publish.GrabberChannelAccess;
import ru.posts.grabber.publish.GrabberPostFactory;
import ru.posts.grabber.token.GrabberTokenProvider;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.GrabberItemEntity;
import ru.posts.persistence.entity.GrabberRunEntity;
import ru.posts.persistence.entity.GrabberRunSourceEntity;
import ru.posts.persistence.entity.GrabberSourceCheckpointEntity;
import ru.posts.persistence.repository.AutomationRuleRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.GrabberRunRepository;
import ru.posts.persistence.repository.GrabberRunSourceRepository;
import ru.posts.persistence.repository.GrabberSourceCheckpointRepository;
import ru.posts.persistence.repository.OutboxRepository;

class GrabberRunProcessorTest {

    private final AutomationRuleRepository rules = mock(AutomationRuleRepository.class);
    private final GrabberRunRepository runs = mock(GrabberRunRepository.class);
    private final GrabberItemRepository items = mock(GrabberItemRepository.class);
    private final ChannelRepository channels = mock(ChannelRepository.class);
    private final GrabberSourceCheckpointRepository checkpoints = mock(GrabberSourceCheckpointRepository.class);
    private final GrabberRunSourceRepository runSources = mock(GrabberRunSourceRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final VkWallFetcher walls = mock(VkWallFetcher.class);
    private final GrabberTokenProvider tokens = mock(GrabberTokenProvider.class);
    private final GrabberPostFactory posts = mock(GrabberPostFactory.class);
    private final GrabberSettingReporter settings = mock(GrabberSettingReporter.class);
    private final GrabberAttemptGuard attemptGuard = mock(GrabberAttemptGuard.class);

    private final Map<UUID, GrabberRunEntity> storedRuns = new HashMap<>();
    private final List<GrabberItemEntity> storedItems = new ArrayList<>();
    private final Map<String, GrabberSourceCheckpointEntity> storedCheckpoints = new HashMap<>();
    private final List<GrabberRunSourceEntity> storedSources = new ArrayList<>();
    private final Map<String, List<SourceCandidate>> wallBySource = new HashMap<>();
    private final Map<String, VkWallFetcher.WallPage> failureBySource = new HashMap<>();
    private final AtomicInteger checkpointSaves = new AtomicInteger();
    private int crashOnCheckpointSave;

    private AutomationRuleEntity rule;
    private ChannelEntity channel;
    private GrabberRunProcessor processor;

    @BeforeEach
    void setUp() {
        rule = new AutomationRuleEntity();
        rule.setId(UUID.randomUUID());
        rule.setWorkspaceId(UUID.randomUUID());
        rule.setProjectId(UUID.randomUUID());
        rule.setCreatedBy(UUID.randomUUID());
        rule.setType("grabber");
        rule.setStatus("active");
        rule.setTargetChannelId(UUID.randomUUID());
        rule.setConfig(new LinkedHashMap<>());
        channel = new ChannelEntity();
        channel.setId(rule.getTargetChannelId());
        channel.setWorkspaceId(rule.getWorkspaceId());
        channel.setNetwork("vk");
        channel.setStatus("active");
        channel.setExternalId("-999");

        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        lenient().when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(rules.findById(rule.getId())).thenReturn(Optional.of(rule));
        lenient().when(rules.findByIdForUpdate(rule.getId())).thenReturn(Optional.of(rule));
        lenient().when(rules.saveAndFlush(any())).thenAnswer(invocation -> {
            AutomationRuleEntity saved = invocation.getArgument(0);
            saved.setVersion(saved.getVersion() + 1);
            return saved;
        });
        lenient().when(channels.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        lenient().when(runs.save(any())).thenAnswer(invocation -> {
            GrabberRunEntity run = invocation.getArgument(0);
            storedRuns.put(run.getId(), run);
            return run;
        });
        lenient()
                .when(runs.findById(any()))
                .thenAnswer(invocation -> Optional.ofNullable(storedRuns.get(invocation.getArgument(0))));
        lenient().when(outbox.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(items.save(any())).thenAnswer(invocation -> {
            GrabberItemEntity item = invocation.getArgument(0);
            storedItems.removeIf(existing -> existing.getId().equals(item.getId()));
            storedItems.add(item);
            return item;
        });
        lenient()
                .when(items.findByRuleIdAndSourceNetworkAndSourceIdAndRemotePostId(any(), any(), any(), any()))
                .thenAnswer(invocation -> storedItems.stream()
                        .filter(item -> invocation.getArgument(2).equals(item.getSourceId()))
                        .filter(item -> invocation.getArgument(3).equals(item.getRemotePostId()))
                        .findFirst());
        lenient()
                .when(items.findByRuleIdAndSourceNetworkAndRemotePostId(any(), any(), any()))
                .thenAnswer(invocation -> storedItems.stream()
                        .filter(item -> invocation.getArgument(2).equals(item.getRemotePostId()))
                        .toList());
        lenient()
                .when(items.findByRuleIdAndStatusInOrderByDetectedAtAsc(any(), any()))
                .thenAnswer(invocation -> {
                    Collection<String> statuses = invocation.getArgument(1);
                    return storedItems.stream()
                            .filter(item -> statuses.contains(item.getStatus()))
                            .toList();
                });
        lenient()
                .when(items.existsByWorkspaceIdAndTargetChannelIdAndContentHashAndStatusNotIn(
                        any(), any(), any(), any()))
                .thenReturn(false);
        lenient().when(items.findRecentWithSimhashByRule(any(), any(), any())).thenReturn(List.of());
        lenient()
                .when(items.findRecentWithSimhashByChannel(any(), any(), any(), any()))
                .thenReturn(List.of());
        lenient()
                .when(items.countByRuleIdAndStatusAndDetectedAtAfter(any(), any(), any()))
                .thenReturn(0L);
        lenient()
                .when(items.countByRuleIdAndStatusInAndDetectedAtAfter(any(), any(), any()))
                .thenAnswer(invocation -> {
                    Collection<String> statuses = invocation.getArgument(1);
                    Instant after = invocation.getArgument(2);
                    return storedItems.stream()
                            .filter(item -> statuses.contains(item.getStatus()))
                            .filter(item -> item.getDetectedAt() != null
                                    && !item.getDetectedAt().isBefore(after))
                            .count();
                });
        lenient()
                .when(items.countByRuleIdAndSourceIdAndStatusInAndDetectedAtAfter(any(), any(), any(), any()))
                .thenReturn(0L);
        lenient()
                .when(items.findFirstByRuleIdAndStatusInOrderByDetectedAtDesc(any(), any()))
                .thenReturn(Optional.empty());
        lenient()
                .when(checkpoints.findByRuleIdAndOwnerId(any(), any()))
                .thenAnswer(invocation -> Optional.ofNullable(storedCheckpoints.get(invocation.getArgument(1))));
        lenient().when(checkpoints.save(any())).thenAnswer(invocation -> {
            if (crashOnCheckpointSave > 0 && checkpointSaves.incrementAndGet() == crashOnCheckpointSave) {
                throw new RuntimeException("crash before checkpoint");
            }
            GrabberSourceCheckpointEntity checkpoint = invocation.getArgument(0);
            storedCheckpoints.put(checkpoint.getOwnerId(), checkpoint);
            return checkpoint;
        });
        lenient().when(runSources.save(any())).thenAnswer(invocation -> {
            GrabberRunSourceEntity row = invocation.getArgument(0);
            storedSources.add(row);
            return row;
        });
        lenient().when(attemptGuard.stillOwns(any(), anyInt())).thenReturn(true);
        lenient().when(attemptGuard.renewLease(any(), anyInt(), any())).thenReturn(true);
        lenient().when(tokens.resolveVkToken(any(), any())).thenReturn(Optional.of("read-token"));
        lenient().when(tokens.resolveTargetUploadToken(any(), any())).thenReturn(Optional.of("user-token"));
        lenient()
                .when(walls.fetchPageWithRetry(any(), any(), anyInt(), anyInt()))
                .thenAnswer(invocation -> {
                    String sourceId = invocation.getArgument(0);
                    if (failureBySource.containsKey(sourceId)) {
                        return failureBySource.get(sourceId);
                    }
                    return page(
                            wallBySource.getOrDefault(sourceId, List.of()),
                            invocation.getArgument(2),
                            invocation.getArgument(3));
                });
        lenient()
                .when(posts.publishItem(any(), any(), any(), any(), any(), anyInt()))
                .thenAnswer(invocation -> {
                    GrabberItemEntity item = invocation.getArgument(1);
                    item.setPostId(UUID.randomUUID());
                    item.setStatus("scheduled");
                    return new GrabberPostFactory.PublishResult(item.getPostId(), List.of(), false);
                });

        GrabberProperties properties = new GrabberProperties();
        processor = new GrabberRunProcessor(
                rules,
                runs,
                items,
                channels,
                mock(RssFetcher.class),
                mock(WebsiteFetcher.class),
                walls,
                tokens,
                posts,
                new SimpleMeterRegistry(),
                outbox,
                tx,
                settings,
                checkpoints,
                runSources,
                properties,
                attemptGuard,
                new ru.posts.grabber.fetch.GrabberVkRateLimitPauseService());
    }

    @Test
    void twentyFiveNewPostsAreCapturedAndARepeatDoesNotDuplicate() {
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.getConfig().put("publish_mode", "moderate");
        disableSimilarity();
        wallBySource.put("-123", postsBetween(1, 20));

        GrabberRunEntity first = processor.process(rule.getId(), null, "scheduled", "t1");

        assertThat(first.getStatus()).isEqualTo("succeeded");
        assertThat(storedItems).isEmpty();
        assertThat(storedCheckpoints.get("-123").getHeadPostId()).isEqualTo(20L);
        assertThat(storedCheckpoints.get("-123").isAnchored()).isTrue();
        assertThat(storedSources.getFirst().getStatus()).isEqualTo(GrabberSourceStatus.ANCHORED);
        assertThat(storedSources.getFirst().getReason()).isEqualTo(GrabberSourceStatus.ANCHOR_SAVED_REASON);
        verify(posts, never()).publishItem(any(), any(), any(), any(), any(), anyInt());

        wallBySource.put("-123", postsBetween(1, 45));
        GrabberRunEntity second = processor.process(rule.getId(), null, "scheduled", "t2");

        assertThat(second.getStatus()).isEqualTo("succeeded");
        assertThat(second.getItemsNew()).isEqualTo(25);
        assertThat(storedItems).hasSize(25);
        assertThat(storedItems).allMatch(item -> "pending_moderation".equals(item.getStatus()));
        assertThat(storedItems).allMatch(item -> item.getSourcePermalink().startsWith("https://vk.com/wall-123_"));
        assertThat(storedItems)
                .extracting(GrabberItemEntity::getRemotePostId)
                .containsExactlyInAnyOrderElementsOf(remoteIds(21, 45));
        assertThat(storedCheckpoints.get("-123").getHeadPostId()).isEqualTo(45L);
        verify(posts, never()).publishItem(any(), any(), any(), any(), any(), anyInt());

        GrabberSourceCheckpointEntity caughtUp = storedCheckpoints.get("-123");
        caughtUp.setHeadPostId(20L);
        caughtUp.setSyncedThroughPostId(20L);
        caughtUp.setCoveredFromPostId(null);
        caughtUp.setAnchored(true);
        GrabberRunEntity third = processor.process(rule.getId(), null, "scheduled", "t3");
        assertThat(storedItems).hasSize(25);
        assertThat(third.getItemsNew()).isZero();
        assertThat(third.getItemsDeduped()).isEqualTo(25);

        int before = storedItems.size();
        GrabberRunEntity repeated = processor.process(rule.getId(), second.getId(), "scheduled", "t2");
        assertThat(repeated.getId()).isEqualTo(second.getId());
        assertThat(storedItems).hasSize(before);
    }

    @Test
    void oneUnavailableWallIsPartialWithAVisibleReason() {
        rule.getConfig().put("source_ids", List.of("-123", "-456"));
        rule.getConfig().put("publish_mode", "moderate");
        rule.getConfig().put("import_history", true);
        disableSimilarity();
        wallBySource.put("-123", postsBetween(1, 1));
        failureBySource.put("-456", VkWallFetcher.WallPage.error(15, "closed read-token"));

        GrabberRunEntity run = processor.process(rule.getId(), null, "manual", "t");

        assertThat(run.getStatus()).isEqualTo("succeeded_partial");
        assertThat(run.getErrorCode()).isEqualTo("partial_sources");
        assertThat(run.getErrorMessage()).contains("Стена недоступна");
        assertThat(run.getErrorMessage()).doesNotContain("read-token");
        assertThat(storedItems).hasSize(1);
        assertThat(storedItems.getFirst().getStatus()).isEqualTo("pending_moderation");
        GrabberRunSourceEntity failed = storedSources.stream()
                .filter(source -> "-456".equals(source.getSourceKey()))
                .findFirst()
                .orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(GrabberSourceStatus.WALL_UNAVAILABLE);
        assertThat(failed.getReason()).isEqualTo("Стена недоступна");
        assertThat(failed.getVkErrorCode()).isEqualTo(15);
        assertThat(failed.getVkErrorMsg()).doesNotContain("read-token");
        verify(posts, never()).publishItem(any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void checkpointIsSavedOnlyAfterItemsPersistAndARestartDoesNotDuplicate() {
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.getConfig().put("publish_mode", "moderate");
        rule.getConfig().put("import_history", true);
        disableSimilarity();
        wallBySource.put("-123", postsBetween(1, 2));
        crashOnCheckpointSave = 1;

        GrabberRunEntity crashed = processor.process(rule.getId(), null, "scheduled", "t1");

        assertThat(crashed.getStatus()).isEqualTo("failed");
        assertThat(storedItems).hasSize(2);
        assertThat(storedCheckpoints).isEmpty();

        GrabberRunEntity restarted = processor.process(rule.getId(), null, "scheduled", "t2");

        assertThat(restarted.getStatus()).isEqualTo("succeeded");
        assertThat(storedItems).hasSize(2);
        assertThat(restarted.getItemsDeduped()).isEqualTo(2);
        assertThat(storedCheckpoints.get("-123").getHeadPostId()).isEqualTo(2L);
        assertThat(storedCheckpoints.get("-123").isAnchored()).isTrue();
    }

    @Test
    void missingChannelTokenImportsTheItemAndPublishesNothing() {
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.getConfig().put("publish_mode", "auto");
        rule.getConfig().put("import_history", true);
        disableSimilarity();
        wallBySource.put("-123", postsBetween(8, 8));
        when(tokens.resolveTargetUploadToken(any(), any())).thenReturn(Optional.empty());

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "t");

        assertThat(run.getStatus()).isEqualTo("succeeded");
        assertThat(storedItems).hasSize(1);
        GrabberItemEntity item = storedItems.getFirst();
        assertThat(item.getStatus()).isEqualTo(GrabberChannelAccess.RECONNECT_STATUS);
        assertThat(item.getSkipReason()).isEqualTo("Переподключите канал");
        assertThat(item.getPostId()).isNull();
        assertThat(item.getSourcePermalink()).isEqualTo("https://vk.com/wall-123_8");
        verify(posts, never()).publishItem(any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void missingReadTokenDoesNotCountTowardAutoPause() {
        rule.getConfig().put("source_ids", List.of("-123"));
        when(tokens.resolveVkToken(any(), any())).thenReturn(Optional.empty());

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "t");

        assertThat(run.getStatus()).isEqualTo("failed");
        assertThat(run.getErrorCode()).isEqualTo("grabber_token_missing");
        assertThat(run.getErrorMessage()).isEqualTo(GrabberSourceStatus.TOKEN_MISSING_REASON);
        assertThat(rule.getConsecutiveFailures()).isZero();
        assertThat(rule.getStatus()).isEqualTo("active");
        assertThat(storedItems).isEmpty();
        assertThat(storedSources).allMatch(source -> GrabberSourceStatus.NOT_CHECKED.equals(source.getStatus()));
        assertThat(storedSources.getFirst().getReason()).isEqualTo(GrabberSourceStatus.TOKEN_MISSING_REASON);
        verify(walls, never()).fetchPageWithRetry(any(), any(), anyInt(), anyInt());
    }

    @Test
    void malformedWallIsNotTreatedAsEmpty() {
        rule.getConfig().put("source_ids", List.of("-123"));
        failureBySource.put("-123", VkWallFetcher.WallPage.malformed("items is not an array"));

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "t");

        assertThat(run.getStatus()).isEqualTo("failed");
        assertThat(storedItems).isEmpty();
        assertThat(storedSources.getFirst().getStatus()).isEqualTo(GrabberSourceStatus.MALFORMED);
        assertThat(storedSources.getFirst().getReason()).isEqualTo("VK вернул некорректный ответ");
        assertThat(rule.getConsecutiveFailures()).isEqualTo(1);
    }

    @Test
    void exhaustedDailyLimitKeepsTheItemWaiting() {
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("rate_limit_per_day", 1);
        rule.getConfig().put("limits", limits);
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.getConfig().put("publish_mode", "auto");
        rule.getConfig().put("import_history", true);
        disableSimilarity();
        wallBySource.put("-123", postsBetween(1, 2));

        processor.process(rule.getId(), null, "scheduled", "t");

        assertThat(storedItems).hasSize(2);
        assertThat(storedItems.stream().filter(item -> "scheduled".equals(item.getStatus())))
                .hasSize(1);
        assertThat(storedItems.stream()
                        .filter(item -> GrabberChannelAccess.AWAITING_LIMIT_STATUS.equals(item.getStatus())))
                .hasSize(1);
        assertThat(storedItems.stream()
                        .filter(item -> GrabberChannelAccess.AWAITING_LIMIT_STATUS.equals(item.getStatus()))
                        .findFirst()
                        .orElseThrow()
                        .getSkipReason())
                .isEqualTo("ожидает лимита");
    }

    @Test
    void catchUpPagesRenewTheLeaseBeforeTheNextWallRead() {
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.getConfig().put("import_history", true);
        rule.getConfig().put("publish_mode", "moderate");
        disableSimilarity();
        wallBySource.put("-123", postsBetween(1, 40));

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "lease", 4);

        assertThat(run.getStatus()).isEqualTo("succeeded");
        assertThat(run.getItemsNew()).isEqualTo(40);
        verify(attemptGuard, atLeast(2)).renewLease(eq(run.getId()), eq(4), any());
    }

    @Test
    void scheduledRunDoesNotBumpConfigVersion() {
        rule.setConfigVersion(4);
        rule.setVersion(7);
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.getConfig().put("publish_mode", "moderate");
        disableSimilarity();
        wallBySource.put("-123", postsBetween(1, 2));

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "t");

        assertThat(run.getStatus()).isEqualTo("succeeded");
        assertThat(rule.getConfigVersion()).isEqualTo(4);
        assertThat(rule.getVersion()).isGreaterThan(7);
    }

    @Test
    void finishedHistoryImportClearsFlagAndBumpsConfigVersion() {
        rule.setConfigVersion(2);
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.getConfig().put("publish_mode", "moderate");
        rule.getConfig().put("import_history", true);
        disableSimilarity();
        wallBySource.put("-123", postsBetween(1, 2));

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "history");

        assertThat(run.getStatus()).isEqualTo("succeeded");
        assertThat(rule.getConfig().get("import_history")).isEqualTo(false);
        assertThat(rule.getConfigVersion()).isEqualTo(3);
    }

    @Test
    void lostLeaseStopsTheScanBeforeVk() {
        rule.getConfig().put("source_ids", List.of("-123"));
        when(attemptGuard.renewLease(any(), anyInt(), any())).thenReturn(false);
        wallBySource.put("-123", postsBetween(1, 5));

        assertThatThrownBy(() -> processor.process(rule.getId(), null, "scheduled", "lost", 4))
                .isInstanceOf(GrabberAttemptLostException.class);
        verify(walls, never()).fetchPageWithRetry(any(), any(), anyInt(), anyInt());
    }

    @Test
    void pausedRuleDoesNotCallVk() {
        rule.getConfig().put("source_ids", List.of("-123"));
        rule.setRateLimitPausedUntil(Instant.now().plusSeconds(3600));
        rule.setRateLimitPauseReason("Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 2026-12-25 18:10");

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "paused");

        assertThat(run.getStatus()).isEqualTo("failed");
        assertThat(run.getErrorCode()).isEqualTo("vk_rate_limit_paused");
        verify(walls, never()).fetchPageWithRetry(any(), any(), anyInt(), anyInt());
    }

    @Test
    void expiredPauseResumesAndCallsVk() {
        rule.getConfig().put("source_ids", List.of("-123"));
        disableSimilarity();
        rule.setRateLimitPausedUntil(Instant.now().minusSeconds(5));
        rule.setRateLimitPauseReason("expired");
        wallBySource.put("-123", postsBetween(1, 3));

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "resume");

        assertThat(run.getStatus()).isEqualTo("succeeded");
        assertThat(rule.getRateLimitPausedUntil()).isNull();
        verify(walls, atLeast(1)).fetchPageWithRetry(any(), any(), anyInt(), anyInt());
    }

    @Test
    void error29PausesRuleAndSkipsRemainingSources() {
        rule.getConfig().put("source_ids", List.of("-123", "-456"));
        failureBySource.put("-123", VkWallFetcher.WallPage.error(29, "Rate limit reached"));

        GrabberRunEntity run = processor.process(rule.getId(), null, "scheduled", "rl");

        assertThat(run.getErrorCode()).isEqualTo("vk_rate_limit_paused");
        assertThat(rule.getRateLimitPausedUntil()).isAfter(Instant.now().plusSeconds(50 * 60));
        assertThat(rule.getRateLimitPauseReason()).contains("VK API #29");
        assertThat(rule.getRateLimitPauseReason()).contains("Rate limit reached");
        verify(walls, never()).fetchPageWithRetry(eq("-456"), any(), anyInt(), anyInt());
    }

    private void disableSimilarity() {
        Map<String, Object> reliability = new LinkedHashMap<>();
        reliability.put("similarity_dedup_enabled", false);
        rule.getConfig().put("reliability", reliability);
    }

    private static VkWallFetcher.WallPage page(List<SourceCandidate> posts, int count, int offset) {
        List<SourceCandidate> newestFirst = posts.stream()
                .sorted(Comparator.comparingLong(VkSourceSync::postId).reversed())
                .toList();
        int from = Math.min(Math.max(offset, 0), newestFirst.size());
        int to = Math.min(from + count, newestFirst.size());
        return VkWallFetcher.WallPage.ok(newestFirst.subList(from, to));
    }

    private static List<SourceCandidate> postsBetween(int from, int to) {
        List<SourceCandidate> out = new ArrayList<>();
        for (int id = from; id <= to; id++) {
            out.add(SourceCandidate.of(
                    "vk",
                    "-123",
                    "wall-123_" + id,
                    "https://vk.com/wall-123_" + id,
                    "-123",
                    "unique body " + id + " " + UUID.randomUUID(),
                    null,
                    List.of(),
                    List.of(),
                    List.of(),
                    false,
                    false,
                    Map.of("is_pinned", false)));
        }
        return out;
    }

    private static List<String> remoteIds(int from, int to) {
        List<String> out = new ArrayList<>();
        for (int id = from; id <= to; id++) {
            out.add("wall-123_" + id);
        }
        return out;
    }
}
