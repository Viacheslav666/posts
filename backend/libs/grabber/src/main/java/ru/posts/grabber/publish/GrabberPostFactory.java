package ru.posts.grabber.publish;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import ru.posts.grabber.ssrf.UrlRedactor;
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
        if (channels.size() == 1 && "reauth_required".equals(channels.getFirst().getStatus())) {
            throw new ChannelReauthRequiredException("Target channel requires reauth");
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
        ensurePublicationPartition(scheduledAt);

        Map<UUID, GrabberMediaResolver.Resolution> resolved = new LinkedHashMap<>();
        for (ChannelEntity destination : channels) {
            var media = !"active".equals(destination.getStatus()) && channels.size() > 1
                    ? GrabberMediaResolver.Resolution.failed(
                            "channel_unavailable", "channel_unavailable", "Group unavailable")
                    : GrabberTargetMode.isRepost(targetMode)
                            ? GrabberMediaResolver.Resolution.ok(List.of(), false)
                            : mediaResolver.resolve(rule, destination, transformed.attachments(), transformed.text());
            if (media.failed()
                    && (channels.size() == 1
                            || GrabberConfigSupport.PUBLISH_MODE_DRAFT.equals(
                                    GrabberConfigSupport.publishMode(rule.getConfig())))) {
                return tx.execute(status -> failLocked(rule, item, media));
            }
            resolved.put(destination.getId(), media);
        }
        final boolean attachmentsEmpty = transformed.attachments().isEmpty();
        final String finalTextLocked = finalText;
        final String repostObjectLocked = repostObject;
        return tx.execute(status -> persistPublished(
                rule,
                item,
                channels,
                actor,
                overrideText,
                finalTextLocked,
                macroCtx,
                resolved,
                attachmentsEmpty,
                scheduledAt,
                targetMode,
                repostObjectLocked,
                plan));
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
            GrabberPublishSchedule.Plan plan) {
        GrabberItemEntity item = lockItem(passed);
        if (item.getPostId() != null) {
            return alreadyPublished(item, passed);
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

        PostEntity post = new PostEntity();
        post.setId(UuidV7.generate());
        post.setWorkspaceId(rule.getWorkspaceId());
        post.setProjectId(rule.getProjectId());
        post.setAuthorId(actor);
        post.setTitle(truncate(finalText, 80));
        Map<String, Object> baseContent = new LinkedHashMap<>();
        baseContent.put("text", finalText == null ? "" : finalText);
        baseContent.put("mediaIds", List.of());
        List<String> sharedAttachments =
                channels.size() == 1 ? resolved.values().iterator().next().attachments() : List.of();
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
        boolean allFailed = resolved.values().stream().allMatch(GrabberMediaResolver.Resolution::failed);
        post.setStatus(draft ? "draft" : allFailed ? "failed" : "scheduled");
        post.setScheduledAt(draft ? null : scheduledAt);
        post.setContentKind("post");
        String sourceType = "rss".equals(rule.getType()) ? "rss" : "grabber";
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
        postRepository.save(post);

        GrabberPublishOptions.Built built = GrabberPublishOptions.build(
                rule.getConfig(),
                macroCtx,
                scheduledAt,
                grabberProperties.getActionButton().isEnabled());
        for (GrabberPublishOptions.Notice notice : built.notices()) {
            settingReporter.reportUserNotice(actor, rule, notice.setting(), notice.code(), notice.message());
        }
        List<UUID> publications = new java.util.ArrayList<>();
        for (ChannelEntity channel : channels) {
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
            if (plan.vkPublishDateEpoch() != null) {
                options.put("vkPublishDate", plan.vkPublishDateEpoch());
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
            pub.setRunAt(scheduledAt);
            pub.setIdempotencyKey(
                    channels.size() == 1
                            ? "grabber-item:" + item.getId()
                            : "grabber:" + item.getId() + ":" + channel.getId());
            pub.setState("pending");
            pub.setCreatedAt(now);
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
        }
        if (!draft && !allFailed) {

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

        item.setPostId(post.getId());
        item.setPublicationIds(publications.toArray(UUID[]::new));
        item.setStatus(draft ? "approved" : allFailed ? "publish_failed" : "scheduled");
        item.setUpdatedAt(now);
        itemRepository.save(item);
        copyPublishState(item, passed);
        return new PublishResult(post.getId(), List.copyOf(publications), false);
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
