package ru.posts.grabber.publish;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.common.uuid.UuidV7;
import ru.posts.grabber.ai.GrabberAiRewriteService;
import ru.posts.grabber.config.GrabberConfigSupport;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.fetch.SourceNames;
import ru.posts.grabber.media.GrabberMediaResolver;
import ru.posts.grabber.notify.GrabberSettingReporter;
import ru.posts.grabber.schedule.GroupStaggerSchedule;
import ru.posts.grabber.ssrf.UrlRedactor;
import ru.posts.grabber.target.GrabberModeMatrix;
import ru.posts.grabber.target.GrabberPublishSchedule;
import ru.posts.grabber.target.GrabberRepostObject;
import ru.posts.grabber.target.GrabberTargetMode;
import ru.posts.grabber.target.PostponedHorizonException;
import ru.posts.grabber.transform.ContentTransformer;
import ru.posts.grabber.transform.MacroExpander;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.GrabberItemEntity;
import ru.posts.persistence.entity.OutboxEntity;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.entity.PostVariantEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PostVariantRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

/**
 * Creates posts/publications for grabber items through the same BE-10 pipeline path (pending
 * publications + outbox). Never publishes out-of-band.
 */
@Component
@Profile("!openapi")
public class GrabberPostFactory {

    private static final Logger log = LoggerFactory.getLogger(GrabberPostFactory.class);

    private final PostRepository postRepository;
    private final PostVariantRepository postVariantRepository;
    private final PublicationRepository publicationRepository;
    private final ChannelRepository channelRepository;
    private final GrabberItemRepository itemRepository;
    private final OutboxRepository outboxRepository;
    private final GrabberMediaResolver mediaResolver;
    private final GrabberAiRewriteService aiRewriteService;
    private final GrabberSettingReporter settingReporter;
    private final GrabberProperties grabberProperties;
    private final TransactionTemplate tx;
    private Random staggerRandom = ThreadLocalRandom.current();
    private ru.posts.grabber.schedule.SafeAutoScheduleService safeAutoSchedule;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSafeAutoSchedule(ru.posts.grabber.schedule.SafeAutoScheduleService safeAutoSchedule) {
        this.safeAutoSchedule = safeAutoSchedule;
    }

    private VkGrabberQueueJdbc vkGrabberQueueJdbc;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setVkGrabberQueueJdbc(VkGrabberQueueJdbc vkGrabberQueueJdbc) {
        this.vkGrabberQueueJdbc = vkGrabberQueueJdbc;
    }

    public GrabberPostFactory(
            PostRepository postRepository,
            PostVariantRepository postVariantRepository,
            PublicationRepository publicationRepository,
            ChannelRepository channelRepository,
            GrabberItemRepository itemRepository,
            OutboxRepository outboxRepository,
            GrabberMediaResolver mediaResolver,
            GrabberAiRewriteService aiRewriteService,
            GrabberSettingReporter settingReporter,
            GrabberProperties grabberProperties,
            PlatformTransactionManager transactionManager) {
        this.postRepository = postRepository;
        this.postVariantRepository = postVariantRepository;
        this.publicationRepository = publicationRepository;
        this.channelRepository = channelRepository;
        this.itemRepository = itemRepository;
        this.outboxRepository = outboxRepository;
        this.mediaResolver = mediaResolver;
        this.aiRewriteService = aiRewriteService;
        this.settingReporter = settingReporter;
        this.grabberProperties = grabberProperties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * Downloads and re-uploads media outside any database transaction, then persists the post in a
     * short transaction that locks the item row.
     */
    public PublishResult publishItem(
            AutomationRuleEntity rule, GrabberItemEntity item, UUID actorId, String overrideText, Instant runAt) {
        return publishItem(rule, item, actorId, overrideText, runAt, 0);
    }

    public PublishResult publishItem(
            AutomationRuleEntity rule,
            GrabberItemEntity item,
            UUID actorId,
            String overrideText,
            Instant runAt,
            int slotIndex) {
        if (item.getPostId() != null) {
            return alreadyPublished(item);
        }
        List<UUID> targetIds = item.getTargetChannelIds().isEmpty() && item.getTargetChannelId() == null
                ? rule.getTargetChannelIds()
                : item.getTargetChannelIds();
        if (targetIds.isEmpty()
                || !rule.getTargetChannelIds().containsAll(targetIds)
                || (targetIds.size() > 1 && !grabberProperties.isMultiTargetEnabled())) {
            throw new ChannelReauthRequiredException("Target list changed or disabled");
        }
        List<ChannelEntity> channels = targetIds.size() == 1
                ? List.of(channelRepository
                        .findByIdAndDeletedAtIsNull(targetIds.getFirst())
                        .orElseThrow(() -> new IllegalStateException("Target channel not found")))
                : channelRepository.findAllById(targetIds);
        if (channels.size() != targetIds.size()
                || channels.stream()
                        .anyMatch(c -> c.getDeletedAt() != null
                                || !rule.getWorkspaceId().equals(c.getWorkspaceId()))) {
            throw new ChannelReauthRequiredException("Target no longer available");
        }
        var paused = new java.util.HashSet<>(channelRepository.pausedVkTargets(rule.getWorkspaceId(), targetIds));
        if (channels.size() == 1
                && "reauth_required".equals(channels.getFirst().getStatus())
                && !paused.contains(channels.getFirst().getId())) {
            throw new ChannelReauthRequiredException("Target channel requires reauth");
        }
        boolean safeMode = false;
        if (safeAutoSchedule != null
                && ru.posts.grabber.schedule.SafeAutoScheduleService.enabled(rule.getConfig())
                && !GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(
                        GrabberConfigSupport.publishMode(rule.getConfig()))) {
            ru.posts.grabber.schedule.SafeAutoScheduleService.Plan safePlan =
                    safeAutoSchedule.plan(rule, item, channels, Instant.now());
            if (safePlan == null) {
                return tx.execute(status -> {
                    GrabberItemEntity locked = lockItem(item);
                    if (locked.getPostId() != null) {
                        return alreadyPublished(locked, item);
                    }
                    locked.setStatus("pending_moderation");
                    locked.setSkipReason("safe_schedule_no_group");
                    locked.setUpdatedAt(Instant.now());
                    itemRepository.save(locked);
                    copyPublishState(locked, item);
                    return new PublishResult(null, List.of(), false);
                });
            }
            UUID chosen = safePlan.groupId();
            channels = channels.stream().filter(c -> c.getId().equals(chosen)).toList();
            targetIds = List.of(chosen);
            safeMode = true;
        }
        String targetModeEarly = GrabberConfigSupport.targetMode(rule.getConfig());
        if (GrabberTargetMode.VK_POSTPONED_REPOST.wire().equals(targetModeEarly)
                && !grabberProperties.isPostponedRepostEnabled()) {
            return failValidation(item, "postponed_repost_unavailable");
        }

        String sourceText = sourceText(item);
        String signerName = signerName(item);
        String sourceName = SourceNames.displayName(
                item.getSourceName(), item.getSourceId(), item.getRawPayload(), rule.getConfig());
        MacroExpander.Context macroCtx =
                MacroExpander.Context.of(sourceName, item.getSourceId(), item.getRemotePostId(), sourceText);
        UUID actor = actorId == null ? rule.getCreatedBy() : actorId;
        GrabberAiRewriteService.Attempt ai;
        ContentTransformer.TransformResult transformed;
        String finalText;
        if (overrideText != null) {
            ai = GrabberAiRewriteService.Attempt.unchanged(overrideText);
            transformed = transformOnce(rule, item, sourceText, macroCtx);
            finalText = finish(rule, item, overrideText, signerName, actor);
        } else {
            ai = aiRewriteService.prepare(rule, item, sourceText, actor);
            String body = ai.applied() ? ai.text() : sourceText;
            transformed = transformOnce(rule, item, body, macroCtx);
            finalText = finish(rule, item, transformed.text(), signerName, actor);
        }

        int maxLen = 4096;
        if (finalText.length() > maxLen) {
            return failValidation(item, "text_too_long");
        }
        if (ai.applied() && !aiRewriteService.charge(rule, item, ai, actor)) {
            transformed = transformOnce(rule, item, sourceText, macroCtx);
            finalText = finish(rule, item, transformed.text(), signerName, actor);
            if (finalText.length() > maxLen) {
                return failValidation(item, "text_too_long");
            }
        }

        Instant now = Instant.now();
        GrabberPublishSchedule.Plan plan;
        try {
            plan = GrabberPublishSchedule.plan(rule.getConfig(), now, runAt, slotIndex);
        } catch (PostponedHorizonException ex) {
            return failValidation(item, "postponed_horizon");
        }
        String targetMode = GrabberConfigSupport.targetMode(rule.getConfig());
        String repostObject = null;
        if (GrabberTargetMode.isRepost(targetMode)) {
            repostObject = GrabberRepostObject.from(item.getSourceId(), item.getRemotePostId(), item.getRawPayload());
            if (repostObject == null) {
                return failValidation(item, "repost_object_missing");
            }
        }
        Instant scheduledAt = plan.pipelineRunAt();
        boolean draftEarly =
                GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(GrabberConfigSupport.publishMode(rule.getConfig()));
        java.util.Set<UUID> safeQueueChannelIds = new java.util.HashSet<>();
        if (vkGrabberQueueJdbc != null) {
            for (ChannelEntity c : channels) {
                if ("vk".equals(c.getNetwork())
                        && c.getSocialAccountId() != null
                        && vkGrabberQueueJdbc.isModeEnabled(c.getSocialAccountId())) {
                    safeQueueChannelIds.add(c.getId());
                }
            }
        }
        List<ChannelEntity> ordered = orderChannels(channels, targetIds);
        long legacyCount = ordered.stream()
                .filter(c -> !safeQueueChannelIds.contains(c.getId()))
                .count();
        boolean stagger = !safeMode && !draftEarly && legacyCount > 1 && GroupStaggerSchedule.enabled(rule.getConfig());
        if (stagger) {
            ordered = new ArrayList<>(ordered);
            Collections.shuffle(ordered, staggerRandom);
        }
        Instant staggerBase =
                plan.vkPublishDateEpoch() == null ? scheduledAt : Instant.ofEpochSecond(plan.vkPublishDateEpoch());
        List<Instant> slotTimes;
        if (stagger) {
            List<Instant> legacyTimes =
                    GroupStaggerSchedule.times(rule.getConfig(), staggerBase, (int) legacyCount, staggerRandom);
            slotTimes = new ArrayList<>(ordered.size());
            int legacyIdx = 0;
            for (ChannelEntity c : ordered) {
                if (safeQueueChannelIds.contains(c.getId())) {
                    // Mode-ON targets use VkGrabberSlotPlanner only (no double delay from GroupStaggerSchedule).
                    slotTimes.add(scheduledAt);
                } else {
                    slotTimes.add(legacyTimes.get(legacyIdx++));
                }
            }
        } else {
            slotTimes = Collections.nCopies(ordered.size(), scheduledAt);
        }
        if (stagger && plan.vkPublishDateEpoch() != null) {
            Instant horizon = now.plus(GrabberModeMatrix.POSTPONED_HORIZON_DAYS, ChronoUnit.DAYS);
            for (int idx = 0; idx < ordered.size(); idx++) {
                if (!safeQueueChannelIds.contains(ordered.get(idx).getId())
                        && slotTimes.get(idx).isAfter(horizon)) {
                    return failValidation(item, "postponed_horizon");
                }
            }
        }
        Instant latestSlot = slotTimes.stream().max(Instant::compareTo).orElse(scheduledAt);
        ensurePublicationPartition(scheduledAt);
        if (latestSlot.isAfter(scheduledAt)) {
            ensurePublicationPartition(latestSlot);
        }
        final List<ChannelEntity> destinations = ordered;

        Map<UUID, GrabberMediaResolver.Resolution> resolved = new LinkedHashMap<>();
        for (ChannelEntity destination : destinations) {
            boolean accountPaused = paused.contains(destination.getId());
            var media = !accountPaused
                            && !"active".equals(destination.getStatus())
                            && !waitingForWall(destination)
                            && destinations.size() > 1
                    ? GrabberMediaResolver.Resolution.failed(
                            "channel_unavailable", "channel_unavailable", "Group unavailable")
                    : GrabberTargetMode.isRepost(targetMode)
                            ? GrabberMediaResolver.Resolution.ok(List.of(), false)
                            : accountPaused
                                    ? mediaResolver.resolveWhilePaused(
                                            rule, destination, transformed.attachments(), transformed.text())
                                    : mediaResolver.resolve(
                                            rule, destination, transformed.attachments(), transformed.text());
            if (media.failed()
                    && (destinations.size() == 1
                            || GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(
                                    GrabberConfigSupport.publishMode(rule.getConfig())))) {
                return tx.execute(status -> failLocked(rule, item, media));
            }
            resolved.put(destination.getId(), media);
        }
        final boolean attachmentsEmpty = transformed.attachments().isEmpty();
        final Instant scheduledAtLocked = scheduledAt;
        final GrabberPublishSchedule.Plan planLocked = plan;
        final String finalTextLocked = finalText;
        final String repostObjectLocked = repostObject;
        return tx.execute(status -> persistPublished(
                rule,
                item,
                destinations,
                actor,
                overrideText,
                finalTextLocked,
                macroCtx,
                resolved,
                attachmentsEmpty,
                scheduledAtLocked,
                targetMode,
                repostObjectLocked,
                planLocked,
                slotTimes,
                stagger));
    }

    private PublishResult failValidation(GrabberItemEntity item, String skipReason) {
        return tx.execute(status -> {
            GrabberItemEntity locked = lockItem(item);
            if (locked.getPostId() != null) {
                return alreadyPublished(locked, item);
            }
            locked.setStatus("failed_validation");
            locked.setSkipReason(skipReason);
            locked.setUpdatedAt(Instant.now());
            itemRepository.save(locked);
            copyPublishState(locked, item);
            return new PublishResult(null, List.of(), false);
        });
    }

    private PublishResult persistPublished(
            AutomationRuleEntity rule,
            GrabberItemEntity passed,
            List<ChannelEntity> channels,
            UUID actor,
            String overrideText,
            String finalText,
            MacroExpander.Context macroCtx,
            Map<UUID, GrabberMediaResolver.Resolution> resolved,
            boolean transformedAttachmentsEmpty,
            Instant scheduledAt,
            String targetMode,
            String repostObject,
            GrabberPublishSchedule.Plan plan,
            List<Instant> slotTimes,
            boolean stagger) {
        GrabberItemEntity item = lockItem(passed);
        if (item.getPostId() != null) {
            return alreadyPublished(item, passed);
        }
        if (safeAutoSchedule != null
                && channels.size() == 1
                && ru.posts.grabber.schedule.SafeAutoScheduleService.enabled(rule.getConfig())
                && !GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(
                        GrabberConfigSupport.publishMode(rule.getConfig()))) {
            ChannelEntity selected = channels.getFirst();
            if (!(item.getTargetChannelIds().isEmpty() ? rule.getTargetChannelIds() : item.getTargetChannelIds())
                    .contains(selected.getId())) {
                throw new IllegalStateException("Recipients changed while preparing media");
            }
            Instant clock = Instant.now();
            Instant earliest = scheduledAt.isAfter(clock) ? scheduledAt : clock;
            if (plan.vkPublishDateEpoch() != null) {
                Instant minimum = clock.plusSeconds(GrabberPublishSchedule.POSTPONED_MIN_LEAD_SECONDS);
                Instant requested = Instant.ofEpochSecond(plan.vkPublishDateEpoch());
                earliest = requested.isAfter(minimum) ? requested : minimum;
            }
            boolean accountSafeQueueOn = vkGrabberQueueJdbc != null
                    && "vk".equals(selected.getNetwork())
                    && selected.getSocialAccountId() != null
                    && vkGrabberQueueJdbc.isModeEnabled(selected.getSocialAccountId());
            if (!accountSafeQueueOn) {
                var reserved = safeAutoSchedule.reserve(rule, item, selected, earliest);
                if (reserved == null) {
                    item.setStatus("pending_moderation");
                    item.setSkipReason("safe_schedule_no_group");
                    item.setUpdatedAt(clock);
                    itemRepository.save(item);
                    copyPublishState(item, passed);
                    return new PublishResult(null, List.of(), false);
                }
                if (plan.vkPublishDateEpoch() != null) {
                    if (reserved.at().isAfter(clock.plus(GrabberModeMatrix.POSTPONED_HORIZON_DAYS, ChronoUnit.DAYS))) {
                        item.setStatus("failed_validation");
                        item.setSkipReason("postponed_horizon");
                        item.setUpdatedAt(clock);
                        itemRepository.save(item);
                        copyPublishState(item, passed);
                        return new PublishResult(null, List.of(), false);
                    }
                    plan = new GrabberPublishSchedule.Plan(clock, reserved.at().getEpochSecond());
                    scheduledAt = clock;
                } else {
                    scheduledAt = reserved.at();
                    ensurePublicationPartition(scheduledAt);
                }
            } else {
                scheduledAt = earliest;
                ensurePublicationPartition(scheduledAt);
            }
            item.setTargetChannelIds(List.of(selected.getId()));
        }
        if (item.getTargetChannelId() != null
                && !resolved.keySet().equals(new java.util.HashSet<>(item.getTargetChannelIds()))) {
            throw new IllegalStateException("Recipients changed while preparing media");
        }
        boolean draft =
                GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(GrabberConfigSupport.publishMode(rule.getConfig()));
        List<PublicationEntity> prior = publicationRepository.findGrabberItemPublications(
                "grabber-item:" + item.getId(), "grabber:" + item.getId() + ":%");
        if (!prior.isEmpty()) {
            PublicationEntity existing = prior.getFirst();
            item.setPostId(existing.getPostId());
            item.setPublicationIds(prior.stream().map(PublicationEntity::getId).toArray(UUID[]::new));
            if (!"published".equals(item.getStatus())) {
                item.setStatus("scheduled");
            }
            item.setUpdatedAt(Instant.now());
            itemRepository.save(item);
            return alreadyPublished(item, passed);
        }
        if (overrideText != null) {
            item.setEditedText(overrideText);
            item.setContentText(overrideText);
        }
        Instant now = Instant.now();
        var pausedTargets = new java.util.HashSet<>(channelRepository.pausedVkTargets(
                rule.getWorkspaceId(),
                channels.stream().map(ChannelEntity::getId).toList()));
        boolean allFailed = resolved.values().stream().allMatch(GrabberMediaResolver.Resolution::failed);
        String sourceType = "rss".equals(rule.getType()) ? "rss" : "grabber";
        List<UUID> publications = new ArrayList<>();
        Map<UUID, List<VkGrabberQueueJdbc.DeliveryRef>> safeQueueDeliveries = new LinkedHashMap<>();
        UUID firstPostId = null;
        boolean multiTarget = channels.size() > 1;

        int groups = stagger ? channels.size() : 1;
        for (int index = 0; index < groups; index++) {
            List<ChannelEntity> postChannels = stagger ? List.of(channels.get(index)) : channels;
            Instant slotAt = stagger ? slotTimes.get(index) : scheduledAt;
            Instant visibleAt =
                    stagger && plan.vkPublishDateEpoch() != null ? slotAt : (stagger ? slotAt : scheduledAt);
            Instant runAt = plan.vkPublishDateEpoch() != null ? scheduledAt : visibleAt;
            Long vkPublishDate = plan.vkPublishDateEpoch() == null
                    ? null
                    : (stagger ? slotAt.getEpochSecond() : plan.vkPublishDateEpoch());

            PostEntity post = newPost(
                    rule,
                    item,
                    actor,
                    finalText,
                    postChannels,
                    resolved,
                    repostObject,
                    draft,
                    visibleAt,
                    sourceType,
                    now);
            postRepository.save(post);
            if (firstPostId == null) {
                firstPostId = post.getId();
            }

            GrabberPublishOptions.Built built = GrabberPublishOptions.build(
                    rule.getConfig(),
                    macroCtx,
                    runAt,
                    grabberProperties.getActionButton().isEnabled());
            if (index == 0) {
                for (GrabberPublishOptions.Notice notice : built.notices()) {
                    settingReporter.reportUserNotice(actor, rule, notice.setting(), notice.code(), notice.message());
                }
            }
            for (ChannelEntity channel : postChannels) {
                var media = resolved.get(channel.getId());
                var stringAttachments = media.attachments();
                boolean carousel = media.carousel();
                Map<String, Object> options = new LinkedHashMap<>(built.options());
                options.remove("primaryAttachmentsMode");
                if (carousel) {
                    options.put("primaryAttachmentsMode", "carousel");
                }
                options.put("grabberTargetMode", targetMode);
                if (repostObject != null) {
                    Map<String, Object> repost = new LinkedHashMap<>();
                    repost.put("object", repostObject);
                    repost.put("message", finalText == null ? "" : finalText);
                    options.put("repost", repost);
                }
                boolean targetSafeQueueOn = vkGrabberQueueJdbc != null
                        && VkGrabberQueueConfig.isGrabberVkWall(channel.getNetwork(), post.getContentKind(), sourceType)
                        && channel.getSocialAccountId() != null
                        && vkGrabberQueueJdbc.isModeEnabled(channel.getSocialAccountId());
                if (vkPublishDate != null && !targetSafeQueueOn) {
                    options.put("vkPublishDate", vkPublishDate);
                }

                PostVariantEntity variant = new PostVariantEntity();
                variant.setId(UuidV7.generate());
                variant.setPostId(post.getId());
                variant.setChannelId(channel.getId());
                variant.setNetwork(channel.getNetwork());
                Map<String, Object> variantContent = new LinkedHashMap<>();
                variantContent.put("text", finalText == null ? "" : finalText);
                variantContent.put("mediaIds", List.of());
                if (!stringAttachments.isEmpty()) {
                    variantContent.put("stringAttachments", stringAttachments);
                }
                variant.setContent(variantContent);
                variant.setOptions(options);
                variant.setCreatedAt(now);
                variant.setUpdatedAt(now);
                postVariantRepository.save(variant);

                if (draft) continue;
                PublicationEntity pub = new PublicationEntity();
                pub.setId(UuidV7.generate());
                pub.setWorkspaceId(rule.getWorkspaceId());
                pub.setPostId(post.getId());
                pub.setVariantId(variant.getId());
                pub.setChannelId(channel.getId());
                pub.setNetwork(channel.getNetwork());
                pub.setRunAt(runAt);
                pub.setIdempotencyKey(
                        multiTarget
                                ? "grabber:" + item.getId() + ":" + channel.getId()
                                : "grabber-item:" + item.getId());
                pub.setState("pending");
                pub.setCreatedAt(now);
                if ((pausedTargets.contains(channel.getId()) || waitingForWall(channel)) && !media.failed()) {
                    pub.setState("waiting_permissions");
                    pub.setErrorCode("missing_required_scopes");
                    pub.setErrorMessage("Публикация ожидает восстановления прав ВКонтакте.");
                }
                if (media.failed()) {
                    pub.setState("failed_permanent");
                    pub.setErrorCode(media.failureCode());
                    boolean unavailable = "channel_unavailable".equals(media.failureReason());
                    boolean incomplete = !unavailable || (repostObject == null && !transformedAttachmentsEmpty);
                    if (incomplete) {
                        pub.setMeta(Map.of("grabber_media_incomplete", true));
                        pub.setErrorCode("grabber_media_incomplete");
                    }
                    pub.setErrorMessage(
                            unavailable
                                    ? incomplete
                                            ? "Нет доступа к группе. После восстановления подготовьте пост с вложениями заново."
                                            : "Восстановите доступ к группе и повторите отправку."
                                    : "Не удалось подготовить вложения. Подготовьте пост заново перед отправкой.");
                }
                publicationRepository.save(pub);
                publications.add(pub.getId());
                if ("pending".equals(pub.getState()) && targetSafeQueueOn) {
                    safeQueueDeliveries
                            .computeIfAbsent(channel.getSocialAccountId(), k -> new ArrayList<>())
                            .add(new VkGrabberQueueJdbc.DeliveryRef(pub.getId(), runAt, runAt));
                }
            }
            if (!draft && !"failed".equals(post.getStatus())) {
                OutboxEntity outbox = new OutboxEntity();
                outbox.setAggregate("post");
                outbox.setAggregateId(post.getId());
                outbox.setEventType("post.scheduled");
                outbox.setPayload(Map.of(
                        "workspaceId", rule.getWorkspaceId().toString(),
                        "postId", post.getId().toString(),
                        "sourceType", sourceType,
                        "itemId", item.getId().toString(),
                        "status", post.getStatus()));
                outbox.setCreatedAt(now);
                outboxRepository.save(outbox);
            }
        }

        if (vkGrabberQueueJdbc != null && !safeQueueDeliveries.isEmpty()) {
            publicationRepository.flush();
            java.time.Duration freshnessTtl = GrabberConfigSupport.freshnessTtl(rule.getConfig());
            for (var entry : safeQueueDeliveries.entrySet()) {
                UUID accountId = entry.getKey();
                if (!vkGrabberQueueJdbc.isModeEnabled(accountId)) {
                    continue;
                }
                vkGrabberQueueJdbc.reserveBatch(accountId, entry.getValue(), freshnessTtl, now, staggerRandom);
            }
        }

        item.setPostId(firstPostId);
        item.setPublicationIds(publications.toArray(UUID[]::new));
        item.setStatus(draft ? "approved" : allFailed ? "publish_failed" : "scheduled");
        item.setUpdatedAt(now);
        itemRepository.save(item);
        copyPublishState(item, passed);
        return new PublishResult(firstPostId, List.copyOf(publications), false);
    }

    // Only the two account-wide reasons restored by VkAccountIncidentJdbc.restoreChannelsAfterWall.
    private static boolean waitingForWall(ChannelEntity channel) {
        String reason = channel.getStatusReason();
        return "vk".equals(channel.getNetwork())
                && "no_permissions".equals(channel.getStatus())
                && reason != null
                && (reason.startsWith("VK не выдал приложению право wall")
                        || reason.startsWith("VK ID returned a token without wall"));
    }

    private PostEntity newPost(
            AutomationRuleEntity rule,
            GrabberItemEntity item,
            UUID actor,
            String finalText,
            List<ChannelEntity> postChannels,
            Map<UUID, GrabberMediaResolver.Resolution> resolved,
            String repostObject,
            boolean draft,
            Instant scheduledAt,
            String sourceType,
            Instant now) {
        PostEntity post = new PostEntity();
        post.setId(UuidV7.generate());
        post.setWorkspaceId(rule.getWorkspaceId());
        post.setProjectId(rule.getProjectId());
        post.setAuthorId(actor);
        post.setTitle(truncate(finalText, 80));
        Map<String, Object> baseContent = new LinkedHashMap<>();
        baseContent.put("text", finalText == null ? "" : finalText);
        baseContent.put("mediaIds", List.of());
        List<String> sharedAttachments = postChannels.size() == 1
                ? resolved.get(postChannels.getFirst().getId()).attachments()
                : List.of();
        if (!sharedAttachments.isEmpty()) {
            baseContent.put("stringAttachments", sharedAttachments);
        }
        if (repostObject != null) {
            Map<String, Object> repost = new LinkedHashMap<>();
            repost.put("object", repostObject);
            repost.put("comment", finalText == null ? "" : finalText);
            repost.put("network", "vk");
            baseContent.put("repost", repost);
        }
        post.setBaseContent(baseContent);
        boolean postFailed = postChannels.stream()
                .allMatch(channel -> resolved.get(channel.getId()).failed());
        post.setStatus(draft ? "draft" : postFailed ? "failed" : "scheduled");
        post.setScheduledAt(draft ? null : scheduledAt);
        post.setContentKind("post");
        post.setSourceType(sourceType);
        Map<String, Object> sourceRef = new LinkedHashMap<>();
        sourceRef.put("ruleId", rule.getId().toString());
        sourceRef.put("itemId", item.getId().toString());
        sourceRef.put("sourceNetwork", item.getSourceNetwork());
        sourceRef.put("sourceId", item.getSourceId());
        sourceRef.put("remotePostId", item.getRemotePostId());
        sourceRef.put("permalink", item.getSourcePermalink());
        sourceRef.put("contentHash", item.getContentHash());
        post.setSourceRef(sourceRef);
        post.setModerationStatus("approved");
        post.setTimezone(GrabberConfigSupport.scheduleTimezone(rule.getConfig()));
        post.setCreatedAt(now);
        post.setUpdatedAt(now);
        return post;
    }

    private static List<ChannelEntity> orderChannels(List<ChannelEntity> channels, List<UUID> targetIds) {
        Map<UUID, ChannelEntity> byId = new LinkedHashMap<>();
        for (ChannelEntity channel : channels) {
            byId.put(channel.getId(), channel);
        }
        List<ChannelEntity> ordered = new ArrayList<>();
        for (UUID id : targetIds) {
            ChannelEntity channel = byId.get(id);
            if (channel != null) {
                ordered.add(channel);
            }
        }
        return ordered;
    }

    void setStaggerRandom(Random random) {
        this.staggerRandom = random;
    }

    private PublishResult failLocked(
            AutomationRuleEntity rule, GrabberItemEntity passed, GrabberMediaResolver.Resolution media) {
        GrabberItemEntity item = lockItem(passed);
        if (item.getPostId() != null) {
            return alreadyPublished(item, passed);
        }
        failItem(rule, item, media);
        itemRepository.save(item);
        copyPublishState(item, passed);
        return new PublishResult(null, List.of(), false);
    }

    private GrabberItemEntity lockItem(GrabberItemEntity item) {
        return itemRepository
                .findByIdForUpdate(item.getId())
                .orElseThrow(() -> new IllegalStateException("Grabber item not found: " + item.getId()));
    }

    private static PublishResult alreadyPublished(GrabberItemEntity item) {
        UUID[] existing = item.getPublicationIds();
        List<UUID> pubs = existing == null ? List.of() : List.of(existing);
        return new PublishResult(item.getPostId(), pubs, true);
    }

    private static PublishResult alreadyPublished(GrabberItemEntity locked, GrabberItemEntity passed) {
        copyPublishState(locked, passed);
        return alreadyPublished(locked);
    }

    private static void copyPublishState(GrabberItemEntity from, GrabberItemEntity to) {
        if (from == to) {
            return;
        }
        to.setPostId(from.getPostId());
        to.setPublicationIds(from.getPublicationIds());
        to.setStatus(from.getStatus());
        to.setSkipReason(from.getSkipReason());
        to.setContentText(from.getContentText());
        to.setEditedText(from.getEditedText());
        to.setUpdatedAt(from.getUpdatedAt());
    }

    private void failItem(AutomationRuleEntity rule, GrabberItemEntity item, GrabberMediaResolver.Resolution media) {
        Instant now = Instant.now();
        String reason = media.failureReason() + (media.failureCode() == null ? "" : ":" + media.failureCode());
        String safeMessage = UrlRedactor.stripQuery(media.failureMessage());
        log.warn(
                "Grabber item not published ruleId={} itemId={} source={} reason={}: {}",
                rule.getId(),
                item.getId(),
                item.getSourcePermalink(),
                reason,
                safeMessage);
        item.setStatus("publish_failed");
        item.setSkipReason(reason);
        item.setUpdatedAt(now);
        if (!GrabberConfigSupport.notifyOnErrors(rule.getConfig())) {
            return;
        }
        if (outboxRepository.existsByAggregateAndAggregateIdAndEventType(
                "grabber_item", item.getId(), "grabber.item_failed")) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("workspaceId", rule.getWorkspaceId().toString());
        payload.put("ruleId", rule.getId().toString());
        payload.put("ruleName", rule.getName() == null ? "" : rule.getName());
        payload.put("itemId", item.getId().toString());
        payload.put("sourcePermalink", item.getSourcePermalink() == null ? "" : item.getSourcePermalink());
        payload.put("reason", reason);
        String message = safeMessage == null ? "" : safeMessage;
        payload.put("errorMessage", message.substring(0, Math.min(message.length(), 500)));
        OutboxEntity outbox = new OutboxEntity();
        outbox.setAggregate("grabber_item");
        outbox.setAggregateId(item.getId());
        outbox.setEventType("grabber.item_failed");
        outbox.setPayload(payload);
        outbox.setCreatedAt(now);
        outboxRepository.save(outbox);
    }

    private static ContentTransformer.TransformResult transformOnce(
            AutomationRuleEntity rule, GrabberItemEntity item, String body, MacroExpander.Context macroCtx) {
        return ContentTransformer.transform(body, item.getAttachmentsJson(), rule.getConfig(), macroCtx);
    }

    private String finish(
            AutomationRuleEntity rule, GrabberItemEntity item, String body, String signerName, UUID actor) {
        String signed = applyAuthorSignature(rule, item, body, signerName, actor);
        String sourceName = SourceNames.displayName(
                item.getSourceName(), item.getSourceId(), item.getRawPayload(), rule.getConfig());
        String text =
                ContentTransformer.withAttribution(signed, rule.getConfig(), sourceName, item.getSourcePermalink());
        return text == null ? "" : text;
    }

    private String applyAuthorSignature(
            AutomationRuleEntity rule, GrabberItemEntity item, String text, String signerName, UUID actor) {
        if (!GrabberConfigSupport.appendAuthorSignature(rule.getConfig())) {
            return text == null ? "" : text;
        }
        if (signed(item) && (signerName == null || signerName.isBlank())) {
            settingReporter.reportUserNotice(
                    actor,
                    rule,
                    "author_signature",
                    "signer_missing",
                    "У поста есть подпись автора, но имя не пришло из VK. Подпись не добавлена.");
            return text == null ? "" : text;
        }
        return ContentTransformer.appendAuthorSignature(text, signerName);
    }

    private static String sourceText(GrabberItemEntity item) {
        Map<String, Object> raw = item.getRawPayload();
        if (raw != null
                && raw.get("source_text") != null
                && !raw.get("source_text").toString().isBlank()) {
            return raw.get("source_text").toString();
        }
        return item.getContentText() == null ? "" : item.getContentText();
    }

    private static String signerName(GrabberItemEntity item) {
        Map<String, Object> raw = item.getRawPayload();
        if (raw == null || raw.get("signer_name") == null) {
            return "";
        }
        return raw.get("signer_name").toString().trim();
    }

    private static boolean signed(GrabberItemEntity item) {
        Map<String, Object> raw = item.getRawPayload();
        if (raw == null || raw.get("signed") == null) {
            return false;
        }
        Object value = raw.get("signed");
        if (value instanceof Boolean flag) {
            return flag;
        }
        return Boolean.parseBoolean(value.toString());
    }

    private static void ensurePublicationPartition(Instant runAt) {
        YearMonth ym = YearMonth.from(runAt.atZone(ZoneOffset.UTC));
        YearMonth min = YearMonth.of(2026, 10);
        YearMonth max = YearMonth.now(ZoneOffset.UTC).plusMonths(18);
        if (ym.isBefore(min) || ym.isAfter(max)) {
            throw new IllegalArgumentException("scheduledAt outside publication partitions (" + min + ".." + max + ")");
        }
    }

    private static String truncate(String text, int max) {
        if (text == null || text.isBlank()) {
            return "Grabber post";
        }
        String t = text.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    public record PublishResult(UUID postId, List<UUID> publicationIds, boolean alreadyPublished) {}

    public static class ChannelReauthRequiredException extends RuntimeException {
        public ChannelReauthRequiredException(String message) {
            super(message);
        }
    }
}
