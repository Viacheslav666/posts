package ru.posts.grabber;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.common.uuid.UuidV7;
import ru.posts.grabber.config.GrabberConfigSupport;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.config.SourceIdNormalizer;
import ru.posts.grabber.dispatch.GrabberAttemptGuard;
import ru.posts.grabber.dispatch.GrabberAttemptLostException;
import ru.posts.grabber.fetch.GrabberSourceStatus;
import ru.posts.grabber.fetch.GrabberVkRateLimitPauseService;
import ru.posts.grabber.fetch.RssFetcher;
import ru.posts.grabber.fetch.SourceCandidate;
import ru.posts.grabber.fetch.SourceNames;
import ru.posts.grabber.fetch.VkSourceSync;
import ru.posts.grabber.fetch.VkWallFetcher;
import ru.posts.grabber.fetch.WebsiteFetcher;
import ru.posts.grabber.filter.GrabberFilters;
import ru.posts.grabber.hash.ContentHasher;
import ru.posts.grabber.hash.SimHasher;
import ru.posts.grabber.log.GrabberLogRedactor;
import ru.posts.grabber.notify.GrabberSettingReporter;
import ru.posts.grabber.publish.GrabberChannelAccess;
import ru.posts.grabber.publish.GrabberPostFactory;
import ru.posts.grabber.target.GrabberDailyWindow;
import ru.posts.grabber.target.GrabberPublishSchedule;
import ru.posts.grabber.token.GrabberTokenProvider;
import ru.posts.grabber.transform.ContentTransformer;
import ru.posts.grabber.transform.MacroExpander;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.GrabberItemEntity;
import ru.posts.persistence.entity.GrabberRunEntity;
import ru.posts.persistence.entity.GrabberRunSourceEntity;
import ru.posts.persistence.entity.GrabberSourceCheckpointEntity;
import ru.posts.persistence.entity.OutboxEntity;
import ru.posts.persistence.repository.AutomationRuleRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.GrabberRunRepository;
import ru.posts.persistence.repository.GrabberRunSourceRepository;
import ru.posts.persistence.repository.GrabberSourceCheckpointRepository;
import ru.posts.persistence.repository.OutboxRepository;

@Service
@Profile("!openapi")
public class GrabberRunProcessor {

    private static final Logger log = LoggerFactory.getLogger(GrabberRunProcessor.class);
    private static final List<String> DEDUP_EXCLUDED = List.of("rejected", "suppressed_dedup", "filtered_out");

    private final AutomationRuleRepository ruleRepository;
    private final GrabberRunRepository runRepository;
    private final GrabberItemRepository itemRepository;
    private final ChannelRepository channelRepository;
    private final RssFetcher rssFetcher;
    private final WebsiteFetcher websiteFetcher;
    private final VkWallFetcher vkWallFetcher;
    private final GrabberTokenProvider tokenProvider;
    private final GrabberPostFactory postFactory;
    private final MeterRegistry meterRegistry;
    private final OutboxRepository outboxRepository;
    private final TransactionTemplate tx;
    private final GrabberSettingReporter settingReporter;
    private final GrabberSourceCheckpointRepository checkpointRepository;
    private final GrabberRunSourceRepository runSourceRepository;
    private final GrabberProperties grabberProperties;
    private final GrabberAttemptGuard attemptGuard;
    private final GrabberVkRateLimitPauseService rateLimitPause;
    private final ThreadLocal<Integer> ownedAttempt = new ThreadLocal<>();
    private ru.posts.grabber.schedule.SafeAutoScheduleService safeAutoSchedule;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSafeAutoSchedule(ru.posts.grabber.schedule.SafeAutoScheduleService safeAutoSchedule) {
        this.safeAutoSchedule = safeAutoSchedule;
    }

    public GrabberRunProcessor(
            AutomationRuleRepository ruleRepository,
            GrabberRunRepository runRepository,
            GrabberItemRepository itemRepository,
            ChannelRepository channelRepository,
            RssFetcher rssFetcher,
            WebsiteFetcher websiteFetcher,
            VkWallFetcher vkWallFetcher,
            GrabberTokenProvider tokenProvider,
            GrabberPostFactory postFactory,
            MeterRegistry meterRegistry,
            OutboxRepository outboxRepository,
            PlatformTransactionManager transactionManager,
            GrabberSettingReporter settingReporter,
            GrabberSourceCheckpointRepository checkpointRepository,
            GrabberRunSourceRepository runSourceRepository,
            GrabberProperties grabberProperties,
            GrabberAttemptGuard attemptGuard,
            GrabberVkRateLimitPauseService rateLimitPause) {
        this.ruleRepository = ruleRepository;
        this.runRepository = runRepository;
        this.itemRepository = itemRepository;
        this.channelRepository = channelRepository;
        this.rssFetcher = rssFetcher;
        this.websiteFetcher = websiteFetcher;
        this.vkWallFetcher = vkWallFetcher;
        this.tokenProvider = tokenProvider;
        this.postFactory = postFactory;
        this.meterRegistry = meterRegistry;
        this.outboxRepository = outboxRepository;
        this.tx = new TransactionTemplate(transactionManager);
        this.settingReporter = settingReporter;
        this.checkpointRepository = checkpointRepository;
        this.runSourceRepository = runSourceRepository;
        this.grabberProperties = grabberProperties;
        this.attemptGuard = attemptGuard;
        this.rateLimitPause = rateLimitPause == null ? new GrabberVkRateLimitPauseService() : rateLimitPause;
    }

    public GrabberRunEntity process(UUID ruleId, UUID runId, String trigger, String traceId) {
        return process(ruleId, runId, trigger, traceId, null);
    }

    /**
     * Not transactional: candidate fetch and {@code publishItem} perform network I/O. Database
     * writes use short {@link TransactionTemplate} transactions (and Spring Data repository
     * transactions) so a pooled connection is not held across downloads or VK uploads.
     *
     * @param ownedAttemptNumber attempt claimed by this worker; null for direct callers that create
     *     the run themselves
     */
    public GrabberRunEntity process(
            UUID ruleId, UUID runId, String trigger, String traceId, Integer ownedAttemptNumber) {
        ownedAttempt.set(ownedAttemptNumber);
        try {
            return doProcess(ruleId, runId, trigger, traceId);
        } finally {
            ownedAttempt.remove();
        }
    }

    private GrabberRunEntity doProcess(UUID ruleId, UUID runId, String trigger, String traceId) {
        Timer.Sample sample = Timer.start(meterRegistry);
        AutomationRuleEntity rule = ruleRepository
                .findById(ruleId)
                .orElseThrow(() -> new IllegalArgumentException("Rule not found: " + ruleId));
        // migrate config on read
        rule.setConfig(GrabberConfigSupport.withDefaults(rule.getConfig()));
        GrabberRunEntity run = runId == null
                ? createRun(rule, trigger, traceId)
                : runRepository.findById(runId).orElseGet(() -> createRun(rule, trigger, traceId));
        if (run.getFinishedAt() != null) {
            return run; // idempotent redelivery of a finished run
        }
        Instant now = Instant.now();
        try {
            ensureAttempt(run.getId());
            if (rule.getTargetChannelIds().size() > 1 && !grabberProperties.isMultiTargetEnabled()) {
                failRun(rule, run, "multi_disabled", "Граббер приостановлен", now, false);
                return run;
            }
            if (!"active".equals(rule.getStatus())) {
                failRun(rule, run, "rule_inactive", "Правило на паузе или в архиве", now, false);
                return run;
            }
            if (rateLimitPause.clearIfExpired(rule, now)) {
                saveRule(rule);
            }
            if (rateLimitPause.isPaused(rule, now)) {
                failRun(
                        rule,
                        run,
                        "vk_rate_limit_paused",
                        rule.getRateLimitPauseReason() == null
                                ? "Граббер приостановлен из-за лимита VK API"
                                : rule.getRateLimitPauseReason(),
                        now,
                        false);
                return run;
            }
            ChannelEntity channel = channelRepository
                    .findByIdAndDeletedAtIsNull(rule.getTargetChannelId())
                    .orElse(null);
            if (channel == null) {
                failRun(rule, run, "ingest_source_unreachable", "Целевой канал не найден", now, true);
                return run;
            }
            if (rule.getTargetChannelIds().size() == 1 && "reauth_required".equals(channel.getStatus())) {
                rule.setStatus("auto_paused");
                rule.setUpdatedAt(now);
                saveRule(rule);
                failRun(rule, run, "channel_reauth_required", GrabberChannelAccess.RECONNECT_REASON, now, true);
                return run;
            }

            VkScan scan = fetchCandidates(rule, run, now);
            if (scan.tokenMissing()) {
                persistSourceRows(scan.sources(), now);
                failRun(rule, run, "grabber_token_missing", GrabberSourceStatus.TOKEN_MISSING_REASON, now, false);
                return run;
            }
            if (scan.rateLimitPaused()) {
                persistSourceRows(scan.sources(), now);
                String reason = rule.getRateLimitPauseReason();
                failRun(
                        rule,
                        run,
                        "vk_rate_limit_paused",
                        reason == null ? "Граббер приостановлен из-за лимита VK API" : reason,
                        now,
                        false);
                return run;
            }
            if (scan.allFailed()) {
                persistSourceRows(scan.sources(), now);
                String summary = sourceSummary(scan.sources());
                failRun(
                        rule,
                        run,
                        "ingest_source_unreachable",
                        summary == null ? "Не удалось проверить источники" : summary,
                        now,
                        true);
                return run;
            }
            List<SourceCandidate> candidates = scan.posts();
            if (safeAutoSchedule != null
                    && ru.posts.grabber.schedule.SafeAutoScheduleService.enabled(rule.getConfig())) {
                candidates = ru.posts.grabber.schedule.SafeAutoSchedulePlanner.interleaveByDonor(
                        candidates, SourceCandidate::sourceId, safeAutoSchedule.lastDonor(rule.getId()));
            }
            run.setSourcesScanned(Math.max(1, countSources(rule)));
            run.setItemsFound(candidates.size());

            int itemsNew = 0;
            int itemsDeduped = 0;
            int itemsPublished = 0;
            String publishMode = GrabberConfigSupport.publishMode(rule.getConfig());
            List<GrabberItemEntity> recentSim = loadRecentSimhash(rule);
            Map<String, Integer> settingSkips = new LinkedHashMap<>();
            Instant anchor = GrabberPublishSchedule.spacedBase(rule.getConfig(), now, lastAcceptedAt(rule));
            int slot = 0;
            int[] publishedSlot = promoteWaiting(rule, channel, publishMode, now, anchor, slot);
            slot = publishedSlot[0];
            itemsPublished += publishedSlot[1];

            for (SourceCandidate candidate : candidates) {
                String skip = GrabberFilters.skipReason(candidate, rule.getConfig(), now);
                String contentHash = ContentHasher.hash(
                        candidate.contentText(), candidate.mediaHashes(), candidate.attachmentCanonicalIds());
                long simhash = SimHasher.fingerprint(candidate.contentText());

                var existing = findExisting(rule, candidate);
                if (existing.isPresent()) {
                    GrabberItemEntity prior = existing.get();
                    if (GrabberDailyWindow.isReopenableRateLimit(prior.getStatus(), prior.getSkipReason())) {
                        itemRepository.delete(prior);
                        itemRepository.flush();
                    } else {
                        itemsDeduped++;
                        continue;
                    }
                }

                if (availableTargets(rule, contentHash).isEmpty()) {
                    persistItem(rule, run, candidate, contentHash, simhash, "suppressed_dedup", "content_hash", now);
                    itemsDeduped++;
                    meterRegistry.counter("grabber_deduped").increment();
                    continue;
                }

                if (GrabberConfigSupport.similarityDedupEnabled(rule.getConfig())
                        && isNearDuplicate(
                                simhash, recentSim, GrabberConfigSupport.similarityThreshold(rule.getConfig()))) {
                    persistItem(rule, run, candidate, contentHash, simhash, "suppressed_dedup", "similarity", now);
                    itemsDeduped++;
                    meterRegistry.counter("grabber_deduped_similarity").increment();
                    continue;
                }

                if (skip != null) {
                    noteSettingSkip(settingSkips, skip);
                    persistItem(rule, run, candidate, contentHash, simhash, "filtered_out", skip, now);
                    continue;
                }

                String limitReason = quotaSkipReasonUnderRuleLock(rule, candidate, now);
                if (limitReason != null) {
                    noteSettingSkip(settingSkips, limitReason);
                    log.info(
                            "Grabber limit ruleId={} setting={} sourceId={} remotePostId={}",
                            rule.getId(),
                            limitReason,
                            candidate.sourceId(),
                            candidate.remotePostId());
                    persistItem(
                            rule,
                            run,
                            candidate,
                            contentHash,
                            simhash,
                            GrabberChannelAccess.AWAITING_LIMIT_STATUS,
                            GrabberChannelAccess.AWAITING_LIMIT_REASON,
                            now);
                    itemsNew++;
                    continue;
                }

                MacroExpander.Context macroCtx = MacroExpander.Context.of(
                        SourceNames.displayName(
                                candidate.sourceName(), candidate.sourceId(), candidate.rawPayload(), rule.getConfig()),
                        candidate.sourceId(),
                        candidate.remotePostId(),
                        candidate.contentText());
                // Attachment stripping is stored for moderation. The text stays the raw source so
                // publishItem is the only place that applies prepend, append and word replacement.
                ContentTransformer.TransformResult transformed = ContentTransformer.transform(
                        candidate.contentText(), candidate.attachments(), rule.getConfig(), macroCtx);
                applyAuthorSignature(rule, candidate, candidate.contentText());

                GrabberItemEntity item =
                        persistItem(rule, run, candidate, contentHash, simhash, initialStatus(publishMode), null, now);
                item.setAttachmentsJson(transformed.attachments());
                itemRepository.save(item);
                recentSim.add(0, item);
                if (recentSim.size() > GrabberConfigSupport.similarityLookback(rule.getConfig())) {
                    recentSim = new ArrayList<>(
                            recentSim.subList(0, GrabberConfigSupport.similarityLookback(rule.getConfig())));
                }

                if (!GrabberConfigSupport.PUBLISH_MODE_AUTO.equals(publishMode)
                        && !GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(publishMode)) {
                    item.setStatus("pending_moderation");
                    itemRepository.save(item);
                    itemsNew++;
                    meterRegistry.counter("grabber_items_new").increment();
                    continue;
                }

                // auto
                if (rule.getTargetChannelIds().size() == 1
                        && !GrabberChannelAccess.canPublish(tokenProvider, channel, rule.getWorkspaceId())) {
                    item.setStatus(GrabberChannelAccess.RECONNECT_STATUS);
                    item.setSkipReason(GrabberChannelAccess.RECONNECT_REASON);
                    itemRepository.save(item);
                    itemsNew++;
                    continue;
                }
                if (rateLimited(rule, now)) {
                    item.setStatus("pending_moderation");
                    item.setSkipReason("rate_limit");
                    itemRepository.save(item);
                    itemsNew++;
                    continue;
                }
                try {
                    GrabberPostFactory.PublishResult published =
                            postFactory.publishItem(rule, item, rule.getCreatedBy(), null, anchor, slot);
                    if (published.postId() != null) {
                        slot++;
                    } else if (item.getSkipReason() != null) {
                        noteSettingSkip(settingSkips, item.getSkipReason());
                    }
                    itemRepository.save(item);
                    itemsNew++;
                    if (published.postId() != null) {
                        itemsPublished++;
                    }
                    meterRegistry.counter("grabber_items_new").increment();
                } catch (GrabberPostFactory.ChannelReauthRequiredException ex) {
                    rule.setStatus("auto_paused");
                    rule.setUpdatedAt(now);
                    saveRule(rule);
                    item.setStatus("failed_ingest");
                    item.setSkipReason("channel_reauth_required");
                    itemRepository.save(item);
                    throw ex;
                } catch (DataIntegrityViolationException ex) {
                    itemsDeduped++;
                }
            }

            reportSettingSkips(rule, settingSkips);

            int newCount = itemsNew;
            int dedupedCount = itemsDeduped;
            int publishedCount = itemsPublished;
            String runStatus = runStatus(scan.sources());
            String sourceSummary = sourceSummary(scan.sources());
            tx.executeWithoutResult(status -> {
                ensureAttempt(run.getId());
                for (GrabberSourceCheckpointEntity checkpoint : scan.checkpoints()) {
                    checkpoint.setUpdatedAt(now);
                    checkpointRepository.save(checkpoint);
                }
                for (GrabberRunSourceEntity source : scan.sources()) {
                    source.setCreatedAt(now);
                    runSourceRepository.save(source);
                }
                run.setItemsNew(newCount);
                run.setItemsDeduped(dedupedCount);
                run.setItemsPublished(publishedCount);
                run.setStatus(runStatus);
                if ("succeeded_partial".equals(runStatus)) {
                    run.setErrorCode("partial_sources");
                    run.setErrorMessage(
                            trim(sourceSummary == null ? "Часть источников не проверена" : sourceSummary, 1000));
                }
                run.setFinishedAt(now);
                runRepository.save(run);

                if (newCount > 0 && GrabberConfigSupport.PUBLISH_MODE_MODERATE.equals(publishMode)) {
                    OutboxEntity outbox = new OutboxEntity();
                    outbox.setAggregate("grabber_run");
                    outbox.setAggregateId(run.getId());
                    outbox.setEventType("grabber.moderation_queued");
                    outbox.setPayload(Map.of(
                            "workspaceId", rule.getWorkspaceId().toString(),
                            "ruleId", rule.getId().toString(),
                            "runId", run.getId().toString(),
                            "itemsNew", newCount,
                            "publishMode", publishMode));
                    outbox.setCreatedAt(now);
                    outboxRepository.save(outbox);
                }

                boolean historyFinished = scan.sources().stream()
                        .allMatch(source -> GrabberSourceStatus.OK.equals(source.getStatus())
                                || GrabberSourceStatus.NO_NEW.equals(source.getStatus()));
                if (Boolean.TRUE.equals(GrabberConfigSupport.importHistoryOverride(rule.getConfig()))
                        && historyFinished
                        && !scan.sources().isEmpty()) {
                    rule.getConfig().put("import_history", false);
                    rule.setConfigVersion(rule.getConfigVersion() + 1);
                }
                rule.setLastRunAt(now);
                rule.setConsecutiveFailures(0);
                rateLimitPause.noteSuccess(rule);
                int interval = GrabberConfigSupport.scanIntervalMinutes(rule.getConfig());
                rule.setNextRunAt(now.plus(interval, ChronoUnit.MINUTES));
                rule.setUpdatedAt(now);
                saveRule(rule);
            });
            return run;
        } catch (GrabberAttemptLostException ex) {
            throw ex;
        } catch (GrabberPostFactory.ChannelReauthRequiredException ex) {
            log.warn("Grabber run lost channel rights ruleId={} runId={}", ruleId, run.getId());
            failRun(rule, run, "channel_reauth_required", GrabberChannelAccess.RECONNECT_REASON, Instant.now(), true);
            return run;
        } catch (Exception ex) {
            log.warn(
                    "Grabber run failed ruleId={} runId={}: {}",
                    ruleId,
                    run.getId(),
                    GrabberLogRedactor.redact(ex.getMessage()));
            failRun(rule, run, "ingest_source_unreachable", "Не удалось проверить источники", Instant.now(), true);
            return run;
        } finally {
            sample.stop(meterRegistry.timer("grabber_run_duration"));
        }
    }

    private List<GrabberItemEntity> loadRecentSimhash(AutomationRuleEntity rule) {
        int lookback = GrabberConfigSupport.similarityLookback(rule.getConfig());
        PageRequest page = PageRequest.of(0, lookback);
        Map<String, Object> cfg = GrabberConfigSupport.withDefaults(rule.getConfig());
        Object rel = cfg.get("reliability");
        String dedupScope = "channel";
        if (rel instanceof Map<?, ?> map && map.get("dedup_scope") != null) {
            dedupScope = map.get("dedup_scope").toString();
        }
        if ("rule".equalsIgnoreCase(dedupScope)) {
            return new ArrayList<>(itemRepository.findRecentWithSimhashByRule(rule.getId(), DEDUP_EXCLUDED, page));
        }
        return new ArrayList<>(itemRepository.findRecentWithSimhashByChannel(
                rule.getWorkspaceId(), rule.getTargetChannelId(), DEDUP_EXCLUDED, page));
    }

    private static boolean isNearDuplicate(long simhash, List<GrabberItemEntity> recent, double threshold) {
        for (GrabberItemEntity item : recent) {
            if (item.getSimhash() == null) {
                continue;
            }
            if (SimHasher.similarEnough(simhash, item.getSimhash(), threshold)) {
                return true;
            }
        }
        return false;
    }

    private String quotaSkipReasonUnderRuleLock(AutomationRuleEntity rule, SourceCandidate candidate, Instant now) {
        return tx.execute(status -> {
            AutomationRuleEntity locked = ruleRepository
                    .findByIdForUpdate(rule.getId())
                    .orElseThrow(() -> new IllegalStateException("Rule not found: " + rule.getId()));
            return quotaSkipReason(locked, candidate, now);
        });
    }

    private String quotaSkipReason(AutomationRuleEntity rule, SourceCandidate candidate, Instant now) {
        if (ru.posts.grabber.schedule.SafeAutoScheduleService.enabled(rule.getConfig())) {
            // Safe mode uses the account budget (400 per day) instead of the rule daily caps.
            return null;
        }
        Instant dayStart = GrabberDailyWindow.start(rule.getConfig(), now);
        int perDay = GrabberConfigSupport.rateLimitPerDay(rule.getConfig());
        if (perDay > 0) {
            long count = itemRepository.countByRuleIdAndStatusInAndDetectedAtAfter(
                    rule.getId(), GrabberDailyWindow.QUOTA_STATUSES, dayStart);
            if (count >= perDay) {
                return GrabberDailyWindow.RATE_LIMIT_PER_DAY;
            }
        }
        int perSource = GrabberConfigSupport.rateLimitPerSourcePerDay(rule.getConfig());
        if (perSource > 0) {
            long count = itemRepository.countByRuleIdAndSourceIdAndStatusInAndDetectedAtAfter(
                    rule.getId(), candidate.sourceId(), GrabberDailyWindow.QUOTA_STATUSES, dayStart);
            if (count >= perSource) {
                return GrabberDailyWindow.RATE_LIMIT_PER_SOURCE;
            }
        }
        return null;
    }

    private Instant lastAcceptedAt(AutomationRuleEntity rule) {
        return itemRepository
                .findFirstByRuleIdAndStatusInOrderByDetectedAtDesc(
                        rule.getId(), List.of("scheduled", "published", "approved", "pending_moderation"))
                .map(GrabberItemEntity::getDetectedAt)
                .orElse(null);
    }

    private static void noteSettingSkip(Map<String, Integer> skips, String reason) {
        if (GrabberSettingReporter.settingForReason(reason) == null) {
            return;
        }
        skips.merge(reason, 1, Integer::sum);
    }

    private void reportSettingSkips(AutomationRuleEntity rule, Map<String, Integer> skips) {
        for (Map.Entry<String, Integer> entry : skips.entrySet()) {
            String setting = GrabberSettingReporter.settingForReason(entry.getKey());
            settingReporter.report(
                    rule,
                    setting,
                    entry.getKey(),
                    GrabberSettingReporter.detailForReason(entry.getKey(), entry.getValue()));
        }
    }

    private VkScan fetchCandidates(AutomationRuleEntity rule, GrabberRunEntity run, Instant now) {
        if ("rss".equals(rule.getType())) {
            String url = GrabberConfigSupport.rssUrl(rule.getConfig());
            int max = rule.getConfig().get("rss_max_items_per_run") instanceof Number n ? n.intValue() : 20;
            return new VkScan(rssFetcher.fetch(url, max), List.of(), List.of(), false);
        }
        if ("website".equals(rule.getType())) {
            return new VkScan(
                    websiteFetcher.fetch(
                            GrabberConfigSupport.websiteUrls(rule.getConfig()),
                            GrabberConfigSupport.websiteSelector(rule.getConfig())),
                    List.of(),
                    List.of(),
                    false);
        }
        List<String> sourceIds = SourceIdNormalizer.normalizeAll(GrabberConfigSupport.sourceIds(rule.getConfig()));
        Optional<String> token = tokenProvider.resolveVkToken(rule.getWorkspaceId(), rule.getTargetChannelId());
        if (token.isEmpty()) {
            List<GrabberRunSourceEntity> rows = new ArrayList<>();
            List<String> keys = sourceIds.isEmpty() ? List.of("") : sourceIds;
            for (String sourceId : keys) {
                rows.add(sourceRow(
                        rule,
                        run,
                        sourceId,
                        null,
                        GrabberSourceStatus.NOT_CHECKED,
                        GrabberSourceStatus.TOKEN_MISSING_REASON,
                        null,
                        null,
                        0,
                        now));
            }
            return new VkScan(List.of(), rows, List.of(), true);
        }
        String accessToken = token.get();
        if (rateLimitPause.syncFromTokenCooldown(rule, accessToken, now)) {
            saveRule(rule);
            List<GrabberRunSourceEntity> rows = new ArrayList<>();
            List<String> keys = sourceIds.isEmpty() ? List.of("") : sourceIds;
            for (String sourceId : keys) {
                rows.add(sourceRow(
                        rule,
                        run,
                        sourceId,
                        null,
                        GrabberSourceStatus.RATE_LIMITED,
                        rule.getRateLimitPauseReason(),
                        rule.getRateLimitLastCode(),
                        null,
                        0,
                        now));
            }
            return new VkScan(List.of(), rows, List.of(), false, true);
        }
        GrabberProperties.Scan limits = grabberProperties.getScan();
        VkSourceSync.Settings settings = new VkSourceSync.Settings(
                limits.getPageSize(), limits.getMaxPages(), limits.getMaxPosts(), limits.getOverlap());
        boolean importHistory = importHistory(rule);
        List<SourceCandidate> posts = new ArrayList<>();
        List<GrabberRunSourceEntity> sources = new ArrayList<>();
        List<GrabberSourceCheckpointEntity> checkpoints = new ArrayList<>();
        boolean rateLimitPaused = false;
        for (String sourceId : sourceIds) {
            if (rateLimitPaused) {
                sources.add(sourceRow(
                        rule,
                        run,
                        sourceId,
                        null,
                        GrabberSourceStatus.NOT_CHECKED,
                        "Проверка остановлена: VK API ограничил частоту запросов",
                        null,
                        null,
                        0,
                        now));
                continue;
            }
            scanVkSource(rule, run, sourceId, accessToken, settings, importHistory, now, posts, sources, checkpoints);
            GrabberRunSourceEntity last = sources.isEmpty() ? null : sources.getLast();
            if (last != null
                    && GrabberSourceStatus.RATE_LIMITED.equals(last.getStatus())
                    && rateLimitPause.applyIfNeeded(rule, accessToken, last.getVkErrorCode(), now)) {
                rateLimitPaused = true;
                saveRule(rule);
            }
        }
        return new VkScan(posts, sources, checkpoints, false, rateLimitPaused);
    }

    private void scanVkSource(
            AutomationRuleEntity rule,
            GrabberRunEntity run,
            String sourceId,
            String accessToken,
            VkSourceSync.Settings settings,
            boolean importHistory,
            Instant now,
            List<SourceCandidate> posts,
            List<GrabberRunSourceEntity> sources,
            List<GrabberSourceCheckpointEntity> checkpoints) {
        heartbeat(run.getId());
        VkWallFetcher.WallPage first = vkWallFetcher.fetchPageWithRetry(sourceId, accessToken, settings.pageSize(), 0);
        if (!first.ok()) {
            String status = classify(first);
            log.warn(
                    "Grabber source skipped ruleId={} sourceId={} status={} vkCode={}",
                    rule.getId(),
                    sourceId,
                    status,
                    first.errorCode());
            sources.add(sourceRow(
                    rule,
                    run,
                    sourceId,
                    null,
                    status,
                    GrabberSourceStatus.reason(status),
                    first.errorCode(),
                    trim(GrabberLogRedactor.redact(VkWallFetcher.redact(first.errorMsg(), accessToken)), 500),
                    0,
                    now));
            return;
        }
        String ownerKey = ownerKey(sourceId, first.items());
        try {
            VkSourceSync.PageSource pages = (offset, count) -> {
                heartbeat(run.getId());
                VkWallFetcher.WallPage page =
                        offset == 0 ? first : vkWallFetcher.fetchPageWithRetry(sourceId, accessToken, count, offset);
                if (!page.ok()) {
                    throw new WallPageException(page);
                }
                return toSeen(page.items());
            };
            GrabberSourceCheckpointEntity stored = loadCheckpoint(rule.getId(), ownerKey, sourceId);
            VkSourceSync.Result result = VkSourceSync.scan(toSyncCheckpoint(stored), importHistory, settings, pages);
            posts.addAll(result.posts());
            checkpoints.add(toCheckpointEntity(rule, stored, ownerKey, result, now));
            String status;
            String reason;
            if (result.anchorOnly()) {
                status = GrabberSourceStatus.ANCHORED;
                reason = GrabberSourceStatus.ANCHOR_SAVED_REASON;
            } else {
                status = result.lagging() ? GrabberSourceStatus.LAGGING : GrabberSourceStatus.NO_NEW;
                if (!result.lagging() && !result.posts().isEmpty()) {
                    status = GrabberSourceStatus.OK;
                }
                reason = GrabberSourceStatus.reason(status);
            }
            sources.add(sourceRow(
                    rule,
                    run,
                    sourceId,
                    ownerKey,
                    status,
                    reason,
                    null,
                    null,
                    result.posts().size(),
                    now));
        } catch (WallPageException ex) {
            String status = classify(ex.page());
            sources.add(sourceRow(
                    rule,
                    run,
                    sourceId,
                    ownerKey,
                    status,
                    GrabberSourceStatus.reason(status),
                    ex.page().errorCode(),
                    trim(
                            GrabberLogRedactor.redact(
                                    VkWallFetcher.redact(ex.page().errorMsg(), accessToken)),
                            500),
                    0,
                    now));
        }
    }

    private boolean importHistory(AutomationRuleEntity rule) {
        Boolean override = GrabberConfigSupport.importHistoryOverride(rule.getConfig());
        if (override != null) {
            return override;
        }
        return grabberProperties.getScan().isImportHistoryOnFirstScan();
    }

    private static String ownerKey(String sourceId, List<SourceCandidate> items) {
        if (items != null && !items.isEmpty() && items.getFirst().sourceId() != null) {
            return items.getFirst().sourceId();
        }
        if (sourceId != null && sourceId.matches("-?\\d+")) {
            return sourceId.startsWith("-") ? sourceId : "-" + sourceId;
        }
        return sourceId == null ? "" : sourceId;
    }

    private GrabberSourceCheckpointEntity loadCheckpoint(UUID ruleId, String ownerKey, String sourceId) {
        Optional<GrabberSourceCheckpointEntity> found = checkpointRepository.findByRuleIdAndOwnerId(ruleId, ownerKey);
        if (found.isEmpty() && sourceId != null && !sourceId.equals(ownerKey)) {
            found = checkpointRepository.findByRuleIdAndOwnerId(ruleId, sourceId);
        }
        return found.orElse(null);
    }

    private static VkSourceSync.Checkpoint toSyncCheckpoint(GrabberSourceCheckpointEntity stored) {
        if (stored == null) {
            return VkSourceSync.Checkpoint.none();
        }
        return new VkSourceSync.Checkpoint(
                stored.getHeadPostId(),
                stored.getHeadPostDate(),
                stored.getSyncedThroughPostId(),
                stored.getCoveredFromPostId(),
                stored.isAnchored());
    }

    private GrabberSourceCheckpointEntity toCheckpointEntity(
            AutomationRuleEntity rule,
            GrabberSourceCheckpointEntity stored,
            String ownerKey,
            VkSourceSync.Result result,
            Instant now) {
        GrabberSourceCheckpointEntity entity = stored == null ? new GrabberSourceCheckpointEntity() : stored;
        if (entity.getId() == null) {
            entity.setId(UuidV7.generate());
        }
        entity.setRuleId(rule.getId());
        entity.setWorkspaceId(rule.getWorkspaceId());
        entity.setOwnerId(ownerKey);
        entity.setHeadPostId(result.checkpoint().headPostId());
        entity.setHeadPostDate(result.checkpoint().headPostDate());
        entity.setSyncedThroughPostId(result.checkpoint().syncedThroughPostId());
        entity.setCoveredFromPostId(result.checkpoint().coveredFromPostId());
        entity.setAnchored(result.checkpoint().anchored());
        entity.setLagging(result.lagging());
        entity.setUpdatedAt(now);
        return entity;
    }

    private static List<VkSourceSync.SeenPost> toSeen(List<SourceCandidate> items) {
        List<VkSourceSync.SeenPost> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (SourceCandidate candidate : items) {
            out.add(new VkSourceSync.SeenPost(
                    VkSourceSync.postId(candidate),
                    candidate.publishedAt(),
                    VkSourceSync.pinned(candidate),
                    candidate));
        }
        return out;
    }

    private static String classify(VkWallFetcher.WallPage page) {
        if (page.malformed()) {
            return GrabberSourceStatus.MALFORMED;
        }
        Integer code = page.errorCode();
        if (code != null && (code == 5 || code == 27 || code == 28)) {
            return GrabberSourceStatus.KEY_INVALID;
        }
        if (code != null && (code == 6 || code == 9 || code == 29)) {
            return GrabberSourceStatus.RATE_LIMITED;
        }
        if (page.httpStatus() != null && page.httpStatus() == 429) {
            return GrabberSourceStatus.RATE_LIMITED;
        }
        if (page.transientFailure()) {
            return GrabberSourceStatus.TRANSIENT;
        }
        return GrabberSourceStatus.WALL_UNAVAILABLE;
    }

    private static GrabberRunSourceEntity sourceRow(
            AutomationRuleEntity rule,
            GrabberRunEntity run,
            String sourceKey,
            String ownerId,
            String status,
            String reason,
            Integer vkCode,
            String vkMsg,
            int itemsFound,
            Instant now) {
        GrabberRunSourceEntity row = new GrabberRunSourceEntity();
        row.setId(UuidV7.generate());
        row.setRunId(run.getId());
        row.setRuleId(rule.getId());
        row.setSourceKey(sourceKey == null ? "" : sourceKey);
        row.setOwnerId(ownerId);
        row.setStatus(status);
        row.setReason(reason);
        row.setVkErrorCode(vkCode);
        row.setVkErrorMsg(vkMsg);
        row.setItemsFound(itemsFound);
        row.setCreatedAt(now);
        return row;
    }

    private void persistSourceRows(List<GrabberRunSourceEntity> sources, Instant now) {
        if (sources == null || sources.isEmpty()) {
            return;
        }
        tx.executeWithoutResult(status -> {
            for (GrabberRunSourceEntity source : sources) {
                source.setCreatedAt(now);
                runSourceRepository.save(source);
            }
        });
    }

    private Optional<GrabberItemEntity> findExisting(AutomationRuleEntity rule, SourceCandidate candidate) {
        Optional<GrabberItemEntity> byKey = itemRepository.findByRuleIdAndSourceNetworkAndSourceIdAndRemotePostId(
                rule.getId(), candidate.sourceNetwork(), candidate.sourceId(), candidate.remotePostId());
        if (byKey.isPresent()) {
            return byKey;
        }
        List<GrabberItemEntity> byRemote = itemRepository.findByRuleIdAndSourceNetworkAndRemotePostId(
                rule.getId(), candidate.sourceNetwork(), candidate.remotePostId());
        if (byRemote == null || byRemote.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(byRemote.getFirst());
    }

    private int[] promoteWaiting(
            AutomationRuleEntity rule,
            ChannelEntity channel,
            String publishMode,
            Instant now,
            Instant anchor,
            int slot) {
        List<GrabberItemEntity> waiting = itemRepository.findByRuleIdAndStatusInOrderByDetectedAtAsc(
                rule.getId(),
                List.of(GrabberChannelAccess.AWAITING_LIMIT_STATUS, GrabberChannelAccess.RECONNECT_STATUS));
        int published = 0;
        for (GrabberItemEntity item : waiting) {
            if (GrabberChannelAccess.AWAITING_LIMIT_STATUS.equals(item.getStatus())) {
                SourceCandidate probe = SourceCandidate.of(
                        item.getSourceNetwork(),
                        item.getSourceId(),
                        item.getRemotePostId(),
                        item.getSourcePermalink(),
                        item.getSourceName(),
                        item.getContentText(),
                        null,
                        List.of(),
                        List.of(),
                        List.of(),
                        false,
                        false,
                        Map.of());
                if (quotaSkipReasonUnderRuleLock(rule, probe, now) != null) {
                    continue;
                }
            }
            if (!GrabberConfigSupport.PUBLISH_MODE_AUTO.equals(publishMode)
                    && !GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(publishMode)) {
                item.setStatus("pending_moderation");
                item.setSkipReason(null);
                item.setUpdatedAt(now);
                itemRepository.save(item);
                continue;
            }
            if (rule.getTargetChannelIds().size() == 1
                    && !GrabberChannelAccess.canPublish(tokenProvider, channel, rule.getWorkspaceId())) {
                item.setStatus(GrabberChannelAccess.RECONNECT_STATUS);
                item.setSkipReason(GrabberChannelAccess.RECONNECT_REASON);
                item.setUpdatedAt(now);
                itemRepository.save(item);
                continue;
            }
            if (rateLimited(rule, now)) {
                item.setStatus("pending_moderation");
                item.setSkipReason("rate_limit");
                item.setUpdatedAt(now);
                itemRepository.save(item);
                continue;
            }
            try {
                GrabberPostFactory.PublishResult result =
                        postFactory.publishItem(rule, item, rule.getCreatedBy(), null, anchor, slot);
                itemRepository.save(item);
                if (result.postId() != null) {
                    slot++;
                    published++;
                }
            } catch (GrabberPostFactory.ChannelReauthRequiredException ex) {
                item.setStatus(GrabberChannelAccess.RECONNECT_STATUS);
                item.setSkipReason(GrabberChannelAccess.RECONNECT_REASON);
                item.setUpdatedAt(now);
                itemRepository.save(item);
            } catch (DataIntegrityViolationException ex) {
                log.info("Grabber promote skipped duplicate itemId={}", item.getId());
            }
        }
        return new int[] {slot, published};
    }

    private static String runStatus(List<GrabberRunSourceEntity> sources) {
        if (sources == null || sources.isEmpty()) {
            return "succeeded";
        }
        boolean anyUnfinished = sources.stream().anyMatch(source -> GrabberSourceStatus.unfinished(source.getStatus()));
        return anyUnfinished ? "succeeded_partial" : "succeeded";
    }

    private static String sourceSummary(List<GrabberRunSourceEntity> sources) {
        if (sources == null || sources.isEmpty()) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        for (GrabberRunSourceEntity source : sources) {
            if (!GrabberSourceStatus.unfinished(source.getStatus())) {
                continue;
            }
            String key = source.getSourceKey() == null || source.getSourceKey().isBlank()
                    ? source.getOwnerId()
                    : source.getSourceKey();
            String reason =
                    source.getReason() == null ? GrabberSourceStatus.reason(source.getStatus()) : source.getReason();
            lines.add((key == null || key.isBlank() ? "Источник" : key) + ": " + reason);
        }
        if (lines.isEmpty()) {
            return null;
        }
        return String.join("\n", lines);
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record VkScan(
            List<SourceCandidate> posts,
            List<GrabberRunSourceEntity> sources,
            List<GrabberSourceCheckpointEntity> checkpoints,
            boolean tokenMissing,
            boolean rateLimitPaused) {

        private VkScan(
                List<SourceCandidate> posts,
                List<GrabberRunSourceEntity> sources,
                List<GrabberSourceCheckpointEntity> checkpoints,
                boolean tokenMissing) {
            this(posts, sources, checkpoints, tokenMissing, false);
        }

        private boolean allFailed() {
            return sources != null
                    && !sources.isEmpty()
                    && sources.stream().allMatch(source -> GrabberSourceStatus.hardFailure(source.getStatus()));
        }
    }

    private static final class WallPageException extends RuntimeException {
        private final VkWallFetcher.WallPage page;

        private WallPageException(VkWallFetcher.WallPage page) {
            super(page.describe());
            this.page = page;
        }

        private VkWallFetcher.WallPage page() {
            return page;
        }
    }

    private List<UUID> availableTargets(AutomationRuleEntity rule, String hash) {
        var claimed = new java.util.HashSet<>(itemRepository.claimedTargets(rule.getWorkspaceId(), hash));
        return rule.getTargetChannelIds().stream()
                .filter(id -> !claimed.contains(id))
                .toList();
    }

    private GrabberItemEntity persistItem(
            AutomationRuleEntity rule,
            GrabberRunEntity run,
            SourceCandidate candidate,
            String contentHash,
            long simhash,
            String status,
            String skipReason,
            Instant now) {
        GrabberItemEntity item = new GrabberItemEntity();
        item.setId(UuidV7.generate());
        item.setRuleId(rule.getId());
        item.setRunId(run.getId());
        item.setWorkspaceId(rule.getWorkspaceId());
        var targets =
                DEDUP_EXCLUDED.contains(status) ? rule.getTargetChannelIds() : availableTargets(rule, contentHash);
        if (targets.isEmpty()) throw new DataIntegrityViolationException("Targets already claimed");
        item.setTargetChannelIds(targets);
        item.setTargetConfigVersion(rule.getConfigVersion());
        item.setSourceNetwork(candidate.sourceNetwork());
        item.setSourceId(candidate.sourceId());
        item.setRemotePostId(candidate.remotePostId());
        item.setSourcePermalink(candidate.sourcePermalink());
        item.setSourceName(SourceNames.displayName(
                candidate.sourceName(), candidate.sourceId(), candidate.rawPayload(), rule.getConfig()));
        item.setContentText(candidate.contentText());
        item.setContentHtml(candidate.contentHtml());
        item.setAttachmentsJson(candidate.attachments() == null ? List.of() : candidate.attachments());
        item.setContentHash(contentHash);
        item.setSimhash(simhash);
        item.setMediaHashes(
                candidate.mediaHashes() == null
                        ? new String[0]
                        : candidate.mediaHashes().toArray(String[]::new));
        item.setStatus(status);
        item.setSkipReason(skipReason);
        item.setRawPayload(truncateRaw(withSourceMarkers(candidate)));
        item.setDetectedAt(now);
        item.setCreatedAt(now);
        item.setUpdatedAt(now);
        try {
            return itemRepository.save(item);
        } catch (DataIntegrityViolationException ex) {
            // concurrent insert — treat as dedup
            return itemRepository
                    .findByRuleIdAndSourceNetworkAndSourceIdAndRemotePostId(
                            rule.getId(), candidate.sourceNetwork(), candidate.sourceId(), candidate.remotePostId())
                    .orElseThrow(() -> ex);
        }
    }

    private String applyAuthorSignature(AutomationRuleEntity rule, SourceCandidate candidate, String text) {
        if (!GrabberConfigSupport.appendAuthorSignature(rule.getConfig())) {
            return text == null ? "" : text;
        }
        String name = signerName(candidate);
        if (candidate.signed() && name.isBlank()) {
            settingReporter.reportUserNotice(
                    rule.getCreatedBy(),
                    rule,
                    "author_signature",
                    "signer_missing",
                    "У поста есть подпись автора, но имя не пришло из VK. Подпись не добавлена.");
            return text == null ? "" : text;
        }
        return ContentTransformer.appendAuthorSignature(text, name);
    }

    private static String signerName(SourceCandidate candidate) {
        Map<String, Object> raw = candidate.rawPayload();
        if (raw == null || raw.get("signer_name") == null) {
            return "";
        }
        return raw.get("signer_name").toString().trim();
    }

    private static Map<String, Object> withSourceMarkers(SourceCandidate candidate) {
        Map<String, Object> raw = new LinkedHashMap<>();
        if (candidate.rawPayload() != null) {
            raw.putAll(candidate.rawPayload());
        }
        if (candidate.contentText() != null) {
            raw.putIfAbsent("source_text", candidate.contentText());
        }
        raw.put("signed", candidate.signed());
        return raw;
    }

    private Map<String, Object> truncateRaw(Map<String, Object> raw) {
        if (raw == null) {
            return null;
        }
        if (raw.size() <= 32) {
            return raw;
        }
        Map<String, Object> kept = new LinkedHashMap<>();
        for (String key : List.of("source_text", "signer_name", "signed")) {
            if (raw.containsKey(key)) {
                kept.put(key, raw.get(key));
            }
        }
        kept.put("truncated", true);
        kept.put("keys", raw.keySet().stream().limit(16).toList());
        return kept;
    }

    private GrabberRunEntity createRun(AutomationRuleEntity rule, String trigger, String traceId) {
        GrabberRunEntity run = new GrabberRunEntity();
        run.setId(UuidV7.generate());
        run.setRuleId(rule.getId());
        run.setWorkspaceId(rule.getWorkspaceId());
        run.setTrigger(trigger == null ? "scheduled" : trigger);
        run.setStatus("running");
        run.setStartedAt(Instant.now());
        run.setTraceId(traceId);
        return runRepository.save(run);
    }

    private void failRun(
            AutomationRuleEntity rule,
            GrabberRunEntity run,
            String code,
            String message,
            Instant now,
            boolean countTowardAutoPause) {
        tx.executeWithoutResult(status -> {
            ensureAttempt(run.getId());
            applyFailure(rule, run, code, message, now, countTowardAutoPause);
        });
        if (countTowardAutoPause) {
            maybeAutoPause(rule);
        }
    }

    private void applyFailure(
            AutomationRuleEntity rule,
            GrabberRunEntity run,
            String code,
            String message,
            Instant now,
            boolean countTowardAutoPause) {
        run.setStatus("failed");
        run.setErrorCode(code);
        run.setErrorMessage(message == null ? null : message.substring(0, Math.min(message.length(), 1000)));
        run.setFinishedAt(now);
        runRepository.save(run);
        rule.setLastRunAt(now);
        if (countTowardAutoPause) {
            rule.setConsecutiveFailures(rule.getConsecutiveFailures() + 1);
        }
        int interval = 180;
        try {
            interval = GrabberConfigSupport.scanIntervalMinutes(rule.getConfig());
        } catch (Exception ignored) {
            // keep default
        }
        if (rule.getRateLimitPausedUntil() != null
                && rule.getRateLimitPausedUntil().isAfter(now)) {
            rule.setNextRunAt(rule.getRateLimitPausedUntil());
        } else {
            rule.setNextRunAt(now.plus(interval, ChronoUnit.MINUTES));
        }
        rule.setUpdatedAt(now);
        saveRule(rule);

        OutboxEntity outbox = new OutboxEntity();
        outbox.setAggregate("grabber_run");
        outbox.setAggregateId(run.getId());
        outbox.setEventType("grabber.error");
        outbox.setPayload(Map.of(
                "workspaceId", rule.getWorkspaceId().toString(),
                "ruleId", rule.getId().toString(),
                "runId", run.getId().toString(),
                "errorCode", code == null ? "" : code,
                "errorMessage", message == null ? "" : message.substring(0, Math.min(message.length(), 500))));
        outbox.setCreatedAt(now);
        outboxRepository.save(outbox);
    }

    private void maybeAutoPause(AutomationRuleEntity rule) {
        if (!GrabberConfigSupport.autoPauseOnErrors(rule.getConfig())) {
            return;
        }
        int threshold = GrabberConfigSupport.autoPauseThreshold(rule.getConfig());
        if (rule.getConsecutiveFailures() >= threshold) {
            rule.setStatus("auto_paused");
            rule.setUpdatedAt(Instant.now());
            saveRule(rule);
        }
    }

    private void ensureAttempt(UUID runId) {
        Integer attempt = ownedAttempt.get();
        if (attempt == null) {
            return;
        }
        if (!attemptGuard.stillOwns(runId, attempt)) {
            throw new GrabberAttemptLostException(runId, attempt);
        }
    }

    /** Keeps a long page walk from being claimed again while this attempt is still reading. */
    private void heartbeat(UUID runId) {
        Integer attempt = ownedAttempt.get();
        if (attempt == null) {
            return;
        }
        Instant until = Instant.now().plus(grabberProperties.getRunLease());
        if (!attemptGuard.renewLease(runId, attempt, until)) {
            throw new GrabberAttemptLostException(runId, attempt);
        }
    }

    /**
     * {@code save} merges into a new managed instance and only then bumps {@code @Version}. Copy the
     * version back so a later save of this same object does not fail with an optimistic lock.
     */
    private void saveRule(AutomationRuleEntity rule) {
        AutomationRuleEntity saved = ruleRepository.saveAndFlush(rule);
        rule.setVersion(saved.getVersion());
        rule.setConfigVersion(saved.getConfigVersion());
    }

    private boolean rateLimited(AutomationRuleEntity rule, Instant now) {
        if (ru.posts.grabber.schedule.SafeAutoScheduleService.enabled(rule.getConfig())) {
            // Safe mode uses the account budget (400 per day) instead of the rule hourly cap.
            return false;
        }
        int perHour = GrabberConfigSupport.rateLimitPerHour(rule.getConfig());
        long publishedLastHour = itemRepository.countByRuleIdAndStatusAndDetectedAtAfter(
                rule.getId(), "scheduled", now.minus(1, ChronoUnit.HOURS));
        publishedLastHour += itemRepository.countByRuleIdAndStatusAndDetectedAtAfter(
                rule.getId(), "published", now.minus(1, ChronoUnit.HOURS));
        return publishedLastHour >= perHour;
    }

    private static String initialStatus(String publishMode) {
        if (GrabberConfigSupport.PUBLISH_MODE_AUTO.equals(publishMode)) {
            return "approved";
        }
        return "pending_moderation";
    }

    private static int countSources(AutomationRuleEntity rule) {
        if ("rss".equals(rule.getType())) {
            return 1;
        }
        if ("website".equals(rule.getType())) {
            return Math.max(
                    1, GrabberConfigSupport.websiteUrls(rule.getConfig()).size());
        }
        return Math.max(
                1,
                SourceIdNormalizer.normalizeAll(GrabberConfigSupport.sourceIds(rule.getConfig()))
                        .size());
    }
}
