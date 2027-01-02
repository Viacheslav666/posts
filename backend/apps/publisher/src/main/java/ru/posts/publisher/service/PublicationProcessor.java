package ru.posts.publisher.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.timelimiter.TimeLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.content.hash.ContentFingerprint;
import ru.posts.persistence.jdbc.MediaAssetLoadJdbc;
import ru.posts.persistence.jdbc.OutboxJdbc;
import ru.posts.persistence.jdbc.PublicationClaim;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.jdbc.RemotePostRegistryJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.config.PublisherProperties;
import ru.posts.publisher.extension.PrePublishHook;
import ru.posts.publisher.media.MediaPublishSupport;
import ru.posts.publisher.metrics.PublicationMetrics;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.ratelimit.VkAccountPublishLimiter;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PublishReconciliation;
import ru.posts.social.api.PublishResult;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.api.SocialApiException;
import ru.posts.social.vk.VkAttachmentRejected;
import ru.posts.social.vk.VkFailureLog;
import ru.posts.social.vk.VkWallPostGate;

@Service
public class PublicationProcessor {

    private static final Logger log = LoggerFactory.getLogger(PublicationProcessor.class);

    private final PublicationLifecycleJdbc lifecycleJdbc;
    private final OutboxJdbc outboxJdbc;
    private final RemotePostRegistryJdbc remotePostRegistryJdbc;
    private final MediaAssetLoadJdbc mediaAssetLoadJdbc;
    private final ScheduledActionsFactory scheduledActionsFactory;
    private final SocialAdapter socialAdapter;
    private final SocialRateLimiter rateLimiter;
    private final CircuitBreaker circuitBreaker;
    private final VkAccountBreakers accountBreakers = new VkAccountBreakers();
    private final TimeLimiter timeLimiter;
    private final Bulkhead bulkhead;
    private final ExecutorService executorService;
    private final TransactionTemplate transactionTemplate;
    private final PublisherProperties properties;
    private final PublicationMetrics metrics;
    private final List<PrePublishHook> prePublishHooks;
    private final MediaPublishSupport mediaPublishSupport;
    private final ChannelAccessResolver channelAccessResolver;
    private final ObjectMapper objectMapper;
    private final VkAccountPublishLimiter vkAccountPublishLimiter;
    private final VkAccountIncidentJdbc accountIncidents;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SafeScheduleFuse safeScheduleFuse;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private VkGrabberQueueJdbc vkGrabberQueueJdbc;

    private Clock clock = Clock.systemUTC();
    private Random safeQueueRandom = ThreadLocalRandom.current();

    void setVkGrabberQueueJdbc(VkGrabberQueueJdbc vkGrabberQueueJdbc) {
        this.vkGrabberQueueJdbc = vkGrabberQueueJdbc;
    }

    void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    void setSafeQueueRandom(Random random) {
        this.safeQueueRandom = random == null ? ThreadLocalRandom.current() : random;
    }

    public PublicationProcessor(
            PublicationLifecycleJdbc lifecycleJdbc,
            OutboxJdbc outboxJdbc,
            RemotePostRegistryJdbc remotePostRegistryJdbc,
            MediaAssetLoadJdbc mediaAssetLoadJdbc,
            ScheduledActionsFactory scheduledActionsFactory,
            SocialAdapter socialAdapter,
            SocialRateLimiter rateLimiter,
            CircuitBreaker socialCircuitBreaker,
            TimeLimiter socialTimeLimiter,
            Bulkhead socialBulkhead,
            ExecutorService publisherVirtualExecutor,
            TransactionTemplate transactionTemplate,
            PublisherProperties properties,
            PublicationMetrics metrics,
            List<PrePublishHook> prePublishHooks,
            MediaPublishSupport mediaPublishSupport,
            ChannelAccessResolver channelAccessResolver,
            ObjectMapper objectMapper,
            VkAccountPublishLimiter vkAccountPublishLimiter,
            VkAccountIncidentJdbc accountIncidents) {
        this.lifecycleJdbc = lifecycleJdbc;
        this.outboxJdbc = outboxJdbc;
        this.remotePostRegistryJdbc = remotePostRegistryJdbc;
        this.mediaAssetLoadJdbc = mediaAssetLoadJdbc;
        this.scheduledActionsFactory = scheduledActionsFactory;
        this.socialAdapter = socialAdapter;
        this.rateLimiter = rateLimiter;
        this.circuitBreaker = socialCircuitBreaker;
        this.timeLimiter = socialTimeLimiter;
        this.bulkhead = socialBulkhead;
        this.executorService = publisherVirtualExecutor;
        this.transactionTemplate = transactionTemplate;
        this.properties = properties;
        this.metrics = metrics;
        this.prePublishHooks = prePublishHooks;
        this.mediaPublishSupport = mediaPublishSupport;
        this.channelAccessResolver = channelAccessResolver;
        this.objectMapper = objectMapper;
        this.vkAccountPublishLimiter = vkAccountPublishLimiter;
        this.accountIncidents = accountIncidents;
    }

    /**
     * Process one publish command. Returns true if the AMQP message should be ack'd.
     */
    public boolean process(UUID publicationId) {
        Optional<PublicationClaim> claimed = transactionTemplate.execute(
                status -> lifecycleJdbc.claimQueued(publicationId, properties.podName(), properties.claimLockTtl()));
        if (claimed == null || claimed.isEmpty()) {
            // Duplicate delivery or already claimed — safe to ack.
            return true;
        }
        PublicationClaim claim = claimed.get();
        MDC.put("publication_id", claim.id().toString());
        MDC.put("workspace_id", claim.workspaceId().toString());
        Instant startedAt = Instant.now();
        try {
            return handleClaim(claim, startedAt);
        } finally {
            MDC.remove("publication_id");
            MDC.remove("workspace_id");
        }
    }

    private boolean handleClaim(PublicationClaim claim, Instant startedAt) {
        ChannelContext attemptedContext = null;
        UUID grantedReservationId = null;
        PostVariantContent content = toContent(claim);
        try {
            // Publications already dispatched to the queue are not shifted when the fuse trips.
            if (safeScheduleFuse != null
                    && "vk".equals(claim.network())
                    && ("grabber".equals(claim.source()) || "rss".equals(claim.source()))
                    && (claim.remotePostId() == null || claim.remotePostId().isBlank())) {
                Instant now = Instant.now();
                Optional<SafeScheduleFuse.Pause> paused = safeScheduleFuse.activePause(claim.channelId(), now);
                if (paused.isPresent() && safeScheduleFuse.appliesTo(claim.postId())) {
                    deferLimiter(
                            claim,
                            Duration.between(now, paused.get().until()),
                            "safe_schedule_pause_vk_" + paused.get().code(),
                            "VK вернул ошибку " + paused.get().code() + ". Публикация продолжится после паузы.");
                    return true;
                }
            }
            // ORD fail-closed (and any other gate) must go through handleFailure — otherwise the
            // publication stays stuck in in_progress and never becomes failed_permanent.
            for (PrePublishHook hook : prePublishHooks) {
                content = hook.beforePublish(claim, content);
            }

            ChannelContext ctx = channelAccessResolver.context(
                    claim.workspaceId(),
                    claim.channelId(),
                    claim.externalChannelId(),
                    Network.fromCode(claim.network()));

            attemptedContext = ctx;
            ChannelAccessResolver.PublishGate gate =
                    "vk".equals(claim.network()) ? channelAccessResolver.publishGate(claim.channelId()) : null;
            if (gate != null && parkIfPermissionsMissing(claim, ctx, gate)) {
                return true;
            }

            String contentFingerprint = contentFingerprint(claim, content);

            if (claim.remotePostId() != null && !claim.remotePostId().isBlank()) {
                finishSuccess(
                        claim,
                        new PublishResult(claim.remotePostId(), null),
                        startedAt,
                        "already_remote",
                        contentFingerprint);
                return true;
            }

            content = mediaPublishSupport.withOptionsMeta(claim, content);
            contentFingerprint = contentFingerprint(claim, content);

            // Retries reconcile first. A confirmed post is not sent again. An inconclusive read
            // without a confirmed idempotency key is not sent again either, unless the user asked.
            if (claim.attempts() > 1) {
                boolean manualRetry = takeManualRetry(claim);
                PublishReconciliation reconciliation = reconcile(ctx, claim, content);
                PublicationOutcomePolicy.Next next = PublicationOutcomePolicy.afterReconcile(
                        reconciliation, confirmedIdempotency(claim), manualRetry);
                if (next == PublicationOutcomePolicy.Next.SUCCESS) {
                    if (vkGrabberQueueJdbc != null
                            && VkGrabberQueueConfig.isGrabberVkWall(
                                    claim.network(), claim.contentKind(), claim.source())) {
                        vkGrabberQueueJdbc.recordSendSuccessByPublication(
                                claim.id(), reconciliation.result().remotePostId(), clock.instant());
                    }
                    finishSuccess(claim, reconciliation.result(), startedAt, "find_existing", contentFingerprint);
                    return true;
                }
                if (isVkGrabberSafeQueueEnabled(claim, ctx)) {
                    Optional<Instant> unknownSince = vkGrabberQueueJdbc.unknownOutcomeSince(claim.id());
                    if (unknownSince.isPresent()) {
                        Instant nowCheck = clock.instant();
                        Instant readyAt =
                                unknownSince.get().plus(VkGrabberQueueConfig.DEFAULT_UNKNOWN_OUTCOME_RECONCILE_DELAY);
                        if (reconciliation != null
                                && reconciliation.status() == PublishReconciliation.Status.NOT_FOUND) {
                            if (nowCheck.isBefore(readyAt)) {
                                deferLimiter(
                                        claim,
                                        Duration.between(nowCheck, readyAt),
                                        VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME,
                                        VkGrabberQueueConfig.russianReason(
                                                VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME));
                                return true;
                            }
                            Optional<Instant> replannedSlot = vkGrabberQueueJdbc.releaseUnknownOutcomeAndReplan(
                                    ctx.socialAccountId(), claim.id(), claim.runAt(), nowCheck, safeQueueRandom);
                            Instant waitUntil =
                                    replannedSlot.orElse(nowCheck.plusSeconds(VkGrabberQueueConfig.MIN_GAP_SECONDS));
                            deferLimiter(
                                    claim,
                                    Duration.between(nowCheck, waitUntil),
                                    VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME_REPLANNED,
                                    VkGrabberQueueConfig.russianReason(
                                            VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME_REPLANNED));
                            return true;
                        }
                        deferLimiter(
                                claim,
                                Duration.ofMinutes(2),
                                VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME,
                                VkGrabberQueueConfig.russianReason(VkGrabberQueueConfig.REASON_UNKNOWN_OUTCOME));
                        return true;
                    }
                }
                if (next == PublicationOutcomePolicy.Next.HOLD) {
                    holdInconclusive(claim, startedAt, "reconcile_inconclusive");
                    return true;
                }
            }

            boolean safeQueueEnabled = isVkGrabberSafeQueueEnabled(claim, ctx);
            if (!"vk".equals(claim.network())) {
                RateLimitDecision decision = rateLimiter.tryAcquire(
                        claim.network(), claim.channelId().toString(), claim.externalChannelId());
                if (!decision.allowed()) {
                    deferLimiter(claim, decision.waitTime(), "rate_limited", "waiting for rate limiter");
                    return true;
                }
            } else if (!safeQueueEnabled) {
                String accountKey = channelAccessResolver.rateLimitKey(claim.channelId());
                RateLimitDecision pace = vkAccountPublishLimiter.tryAcquire(accountKey);
                if (!pace.allowed()) {
                    deferLimiter(claim, pace.waitTime(), "rate_limited", "waiting for VK account publish slot");
                    return true;
                }
            }

            // BE-23/BE-28: options + mediaIds → meta; upload or inline-media enrich before publish.
            var lostScopes = gate != null && gate.scopesConfirmed() ? gate.lostScopes() : java.util.Set.<String>of();
            MediaPublishSupport.EnrichResult enriched =
                    mediaPublishSupport.enrichDetailed(claim, content, socialAdapter, ctx, true, lostScopes);
            content = enriched.content();
            contentFingerprint = contentFingerprint(claim, content);

            // BE-33 L2: record publish intent before the social call for own-post recognition.
            String fingerprint = contentFingerprint;
            Instant intentExpires = Instant.now().plus(Duration.ofHours(1));
            String intentFingerprint = fingerprint;
            transactionTemplate.executeWithoutResult(status -> remotePostRegistryJdbc.insertIntent(
                    claim.channelId(), claim.idempotencyKey(), intentFingerprint, intentExpires));

            boolean legacyBypass = false;
            if (safeQueueEnabled) {
                Instant guardNow = clock.instant();
                VkGrabberQueueJdbc.SendPermit permit = vkGrabberQueueJdbc.tryAcquireSendPermit(
                        ctx.socialAccountId(),
                        claim.id(),
                        claim.runAt(),
                        claim.safeQueueVersion(),
                        properties.podName(),
                        properties.claimLockTtl(),
                        guardNow,
                        safeQueueRandom);
                switch (permit.outcome()) {
                    case BYPASS_MODE_OFF -> {
                        // Pre-existing grabber delivery (created before the account enabled the
                        // mode): identical to legacy behaviour, including the VK account limiter
                        // and VK native postponed publish_date.
                        legacyBypass = true;
                    }
                    case STALE -> {
                        transactionTemplate.executeWithoutResult(
                                status -> lifecycleJdbc.releaseStaleClaim(claim.id(), claim.runAt()));
                        log.info(
                                "vk.grabber.safe_queue.stale publicationId={} reason={}",
                                claim.id(),
                                permit.reasonCode());
                        return true;
                    }
                    case EXPIRED -> {
                        log.info("vk.grabber.safe_queue.expired publicationId={}", claim.id());
                        return true;
                    }
                    case DEFER -> {
                        Duration wait = Duration.between(guardNow, permit.deferUntil());
                        deferLimiter(
                                claim,
                                wait,
                                permit.reasonCode(),
                                VkGrabberQueueConfig.russianReason(permit.reasonCode()));
                        return true;
                    }
                    case GRANTED -> grantedReservationId = permit.reservationId();
                }
            }

            if (legacyBypass && "vk".equals(claim.network())) {
                String accountKey = channelAccessResolver.rateLimitKey(claim.channelId());
                RateLimitDecision pace = vkAccountPublishLimiter.tryAcquire(accountKey);
                if (!pace.allowed()) {
                    deferLimiter(claim, pace.waitTime(), "rate_limited", "waiting for VK account publish slot");
                    return true;
                }
            }

            if (safeQueueEnabled && !legacyBypass) {
                content = stripVkPublishDate(content);
            }

            PublishResult result;
            try {
                result = invokeSocial(ctx, content, claim);
            } catch (Exception publishEx) {
                if ("vk".equals(claim.network())
                        && isVkAuthErrorFive(unwrap(publishEx))
                        && ctx.socialAccountId() != null
                        && ctx.tokenVersion() != null) {
                    ChannelContext freshCtx = channelAccessResolver.context(
                            claim.workspaceId(),
                            claim.channelId(),
                            claim.externalChannelId(),
                            Network.fromCode(claim.network()));
                    if (isFreshAccountToken(ctx, freshCtx)) {
                        attemptedContext = freshCtx;
                        ChannelAccessResolver.PublishGate freshGate =
                                channelAccessResolver.publishGate(claim.channelId());
                        if (freshGate != null && parkIfPermissionsMissing(claim, freshCtx, freshGate)) {
                            return true;
                        }
                        log.info(
                                "vk.publish.retry_after_token_rotation socialAccountId={} oldTokenVersion={} newTokenVersion={}",
                                freshCtx.socialAccountId(),
                                ctx.tokenVersion(),
                                freshCtx.tokenVersion());
                        result = invokeSocial(freshCtx, content, claim);
                    } else {
                        throw publishEx;
                    }
                } else if ("vk".equals(claim.network())
                        && enriched.usedAccountCachedMedia()
                        && VkAttachmentRejected.matches(unwrap(publishEx))) {
                    mediaPublishSupport.dropAccountCache(claim, ctx);
                    enriched = mediaPublishSupport.enrichDetailed(
                            claim,
                            mediaPublishSupport.withOptionsMeta(claim, toContent(claim)),
                            socialAdapter,
                            ctx,
                            false,
                            lostScopes);
                    content = safeQueueEnabled && !legacyBypass
                            ? stripVkPublishDate(enriched.content())
                            : enriched.content();
                    fingerprint = contentFingerprint(claim, content);
                    result = invokeSocial(ctx, content, claim);
                } else {
                    throw publishEx;
                }
            }
            if (grantedReservationId != null && vkGrabberQueueJdbc != null) {
                vkGrabberQueueJdbc.recordSendSuccess(grantedReservationId, result.remotePostId(), clock.instant());
                grantedReservationId = null;
            }
            mediaPublishSupport.cacheUploadedFromPublish(claim.channelId(), result);
            if ("vk".equals(claim.network()) && !"story".equals(claim.contentKind())) {
                vkAccountPublishLimiter.recordWallPost(channelAccessResolver.rateLimitKey(claim.channelId()));
            }
            finishSuccess(claim, result, startedAt, "published", fingerprint);
            return true;
        } catch (Exception ex) {
            if (grantedReservationId != null && vkGrabberQueueJdbc != null) {
                ErrorClass errClass = classify(unwrap(ex));
                if (errClass == ErrorClass.UNKNOWN_OUTCOME) {
                    vkGrabberQueueJdbc.recordSendUnknownOutcome(grantedReservationId, clock.instant());
                } else {
                    vkGrabberQueueJdbc.recordSendRefused(grantedReservationId, clock.instant());
                }
            }
            return handleFailure(claim, startedAt, ex, attemptedContext);
        }
    }

    private PublishReconciliation reconcile(ChannelContext ctx, PublicationClaim claim, PostVariantContent content) {
        try {
            if ("story".equals(claim.contentKind())) {
                // An empty result is a completed lookup. OK Moments and the emulator dedupe a
                // second send by idempotency key. A thrown read stays inconclusive below.
                return socialAdapter
                        .findExistingStory(ctx, claim.idempotencyKey(), content)
                        .map(PublishReconciliation::confirmed)
                        .orElseGet(PublishReconciliation::notFound);
            }
            return socialAdapter.reconcile(ctx, claim.idempotencyKey(), content);
        } catch (RuntimeException ex) {
            return PublishReconciliation.inconclusive();
        }
    }

    /** VK wall.post and stories.send guid when the publication has an idempotency key. */
    private static boolean confirmedIdempotency(PublicationClaim claim) {
        return "vk".equals(claim.network())
                && claim.idempotencyKey() != null
                && !claim.idempotencyKey().isBlank();
    }

    private boolean takeManualRetry(PublicationClaim claim) {
        Boolean taken = transactionTemplate.execute(status -> lifecycleJdbc.takeManualRetry(claim.id(), claim.runAt()));
        return Boolean.TRUE.equals(taken);
    }

    private void holdInconclusive(PublicationClaim claim, Instant startedAt, String errorCode) {
        String human = PublicationFailedEvent.russianMessage(claim.network(), errorCode, null);
        String failureMeta = failureMetaJson(null, null, null, human, errorCode, null);
        transactionTemplate.executeWithoutResult(status -> {
            lifecycleJdbc.markFailedPermanent(claim.id(), claim.runAt(), errorCode, human, failureMeta);
            lifecycleJdbc.recordAttempt(
                    claim.id(),
                    claim.runAt(),
                    claim.attempts(),
                    startedAt,
                    Instant.now(),
                    null,
                    errorCode,
                    failureMeta == null ? excerpt(human) : failureMeta);
            outboxJdbc.append(
                    "publication",
                    claim.id(),
                    "publication.failed",
                    PublicationFailedEvent.payload(
                            objectMapper,
                            claim.network(),
                            errorCode,
                            claim.workspaceId(),
                            claim.postId(),
                            claim.channelId(),
                            claim.id(),
                            human));
        });
        metrics.recordFailure(claim.network(), "reconcile_inconclusive");
    }

    private PublishResult invokeSocial(ChannelContext ctx, PostVariantContent content, PublicationClaim claim)
            throws Exception {
        Callable<PublishResult> publishCall = () -> {
            if ("story".equals(claim.contentKind())) {
                return socialAdapter.publishStory(ctx, content, claim.idempotencyKey());
            }
            return socialAdapter.publish(ctx, content, claim.idempotencyKey());
        };
        Callable<PublishResult> withBulkhead = Bulkhead.decorateCallable(bulkhead, publishCall);
        Callable<PublishResult> guarded = CircuitBreaker.decorateCallable(circuitBreaker, withBulkhead);
        Callable<PublishResult> withCb = "vk".equals(claim.network()) && ctx.socialAccountId() != null
                ? CircuitBreaker.decorateCallable(accountBreakers.forAccount(ctx.socialAccountId()), guarded)
                : guarded;
        Callable<PublishResult> withTimeout =
                () -> timeLimiter.executeFutureSupplier(() -> CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                return withCb.call();
                            } catch (Exception e) {
                                if (e instanceof RuntimeException runtime) {
                                    throw runtime;
                                }
                                throw new RuntimeException(e);
                            }
                        },
                        executorService));
        return withTimeout.call();
    }

    private boolean parkIfPermissionsMissing(
            PublicationClaim claim, ChannelContext ctx, ChannelAccessResolver.PublishGate gate) {
        boolean missingWall = gate.scopesConfirmed()
                && (ctx.grantedScopes() == null
                        || !ru.posts.social.vk.VkErrorPolicy.hasScope(ctx.grantedScopes(), "wall"));
        if (!gate.publishingPaused() && !gate.refreshUncertain() && !missingWall) {
            return false;
        }
        String human = "Публикация ожидает восстановления доступа ВКонтакте. Пост сохранён.";
        transactionTemplate.executeWithoutResult(status ->
                lifecycleJdbc.markWaitingPermissions(claim.id(), claim.runAt(), "waiting_permissions", human));
        return true;
    }

    private boolean handleFailure(
            PublicationClaim claim, Instant startedAt, Exception ex, ChannelContext attemptedContext) {
        UUID attemptedAccount = attemptedContext == null ? null : attemptedContext.socialAccountId();
        Throwable root = unwrap(ex);
        if (root instanceof CallNotPermittedException && "vk".equals(claim.network())) {
            deferLimiter(claim, Duration.ofSeconds(30), "vk_circuit_open", "Временная пауза запросов ВКонтакте");
            return true;
        }
        ErrorClass errorClass = classify(root);
        if ("vk".equals(claim.network())
                && root instanceof ru.posts.security.oauth.VkIdUserTokenRefresher.RefreshBlocked blocked) {
            String human = "invalid_grant".equals(blocked.reason())
                    ? "Переподключите аккаунт ВКонтакте. Пост сохранён."
                    : "Не удалось подтвердить обновление доступа ВКонтакте. Пост сохранён.";
            transactionTemplate.executeWithoutResult(
                    status -> lifecycleJdbc.markWaitingPermissions(claim.id(), claim.runAt(), blocked.reason(), human));
            return true;
        }
        Integer httpStatus =
                root instanceof SocialApiException social ? social.httpStatus().orElse(null) : null;
        SocialApiException social = root instanceof SocialApiException s ? s : null;
        String reasonCode = social == null ? null : social.reasonCode().orElse(null);
        String errorCode = reasonCode != null && !reasonCode.isBlank()
                ? reasonCode
                : errorClass.name().toLowerCase(Locale.ROOT);
        String rawMessage = root.getMessage() == null ? root.toString() : root.getMessage();
        String providerCode = social == null ? null : social.providerCode().orElse(null);
        String providerMethod = social == null ? null : social.method().orElse(null);
        String providerSubcode =
                social == null ? null : social.providerSubcode().orElse(null);
        if (isUnconfirmedVkAuth(claim.network(), providerCode, claim.contentKind())) {
            // A single method rejection cannot establish revocation across every channel.
            errorClass = ErrorClass.PERMISSION;
            errorCode = diagnoseRejection(attemptedContext, providerMethod);
            rawMessage = "ВКонтакте отклонил запрос. Публикация ожидает проверки доступа.";
        }
        boolean communityWallDenied =
                "vk".equals(claim.network()) && isCommunityWallDenial(providerMethod, providerCode, rawMessage);
        if (communityWallDenied) {
            // A profile-type error on one community does not establish a global loss of wall.
            errorClass = ErrorClass.PERMISSION;
            errorCode = "community_wall_denied";
        }
        boolean vkNoPermissions = !communityWallDenied
                && (VkWallPostGate.PROFILE_TYPE_ERROR.equals(providerCode)
                        || VkWallPostGate.isBlockMessage(rawMessage)
                        || VkWallPostGate.isCommunityWallDenial(rawMessage));
        if (vkNoPermissions) {
            errorCode = "no_permissions";
        }
        final String denialMessage = VkWallPostGate.profileTypeErrorMessage(claim.externalChannelId(), null);
        final String message = VkFailureLog.redact(vkNoPermissions ? denialMessage : rawMessage);
        if ("vk".equals(claim.network())
                && providerCode == null
                && reasonCode != null
                && reasonCode.startsWith("missing_scope:")) {
            log.warn(
                    "vk.permission.denied origin=LOCAL_PRECHECK reason={} tokenVersion={}",
                    reasonCode,
                    social.tokenVersion().orElse(null));
        } else if ("vk".equals(claim.network())) {
            VkFailureLog.warn(log, providerMethod, providerCode, providerSubcode, message, null);
        }

        if (isInternalLimiterRefusal(social)) {
            Duration wait = social.retryAfter().orElse(Duration.ofSeconds(1));
            deferLimiter(claim, wait, "rate_limited", "waiting for rate limiter");
            return true;
        }

        if (errorClass == ErrorClass.RATE_LIMITED) {
            Duration retryAfter =
                    social != null ? social.retryAfter().orElse(Duration.ofSeconds(5)) : Duration.ofSeconds(5);
            String limitKey = rateLimitKey(claim);
            String chatKey = "vk".equals(claim.network()) ? null : claim.externalChannelId();
            // Short 429: wait via next_attempt_at only. Long flood / VK error 9 → AIMD key block
            // (02-backend.md §5.4: flood control → block key up to 1 h).
            if ("vk".equals(claim.network()) && retryAfter.compareTo(Duration.ofMinutes(5)) >= 0) {
                rateLimiter.penalize(claim.network(), limitKey, chatKey, retryAfter);
            } else if (retryAfter.compareTo(Duration.ofSeconds(30)) >= 0) {
                rateLimiter.penalize(claim.network(), limitKey, chatKey, retryAfter);
            }
        }

        if ("15".equals(providerCode) && errorClass == ErrorClass.AUTH) {
            errorClass = ErrorClass.PERMISSION;
            if (reasonCode == null || reasonCode.isBlank()) {
                errorCode = "vk_unknown:" + (providerMethod == null ? "vk" : providerMethod) + ":15";
            }
        }

        if (errorClass == ErrorClass.UNKNOWN_OUTCOME) {
            ChannelContext ctx = channelAccessResolver.context(
                    claim.workspaceId(),
                    claim.channelId(),
                    claim.externalChannelId(),
                    Network.fromCode(claim.network()));
            boolean manualRetry = takeManualRetry(claim);
            PublishReconciliation reconciliation =
                    reconcile(ctx, claim, mediaPublishSupport.withOptionsMeta(claim, toContent(claim)));
            PublicationOutcomePolicy.Next next =
                    PublicationOutcomePolicy.afterReconcile(reconciliation, confirmedIdempotency(claim), manualRetry);
            if (next == PublicationOutcomePolicy.Next.SUCCESS) {
                if (vkGrabberQueueJdbc != null
                        && VkGrabberQueueConfig.isGrabberVkWall(claim.network(), claim.contentKind(), claim.source())) {
                    vkGrabberQueueJdbc.recordSendSuccessByPublication(
                            claim.id(), reconciliation.result().remotePostId(), clock.instant());
                }
                finishSuccess(
                        claim,
                        reconciliation.result(),
                        startedAt,
                        "recovered_unknown_outcome",
                        contentFingerprint(claim, toContent(claim)));
                return true;
            }
            if (next == PublicationOutcomePolicy.Next.HOLD) {
                holdInconclusive(claim, startedAt, "reconcile_inconclusive");
                return true;
            }
            errorClass = ErrorClass.RETRYABLE;
            errorCode = "unknown_outcome";
        }

        String human = PublicationFailedEvent.russianMessage(claim.network(), errorCode, message);
        Integer tokenVersion = social == null ? null : social.tokenVersion().orElse(null);
        String failureMeta =
                failureMetaJson(providerMethod, providerCode, providerSubcode, message, errorCode, tokenVersion);
        String attemptExcerpt = failureMeta != null ? failureMeta : excerpt(message);

        if (safeScheduleFuse != null
                && "vk".equals(claim.network())
                && SafeScheduleFuse.isFuseError(providerCode)
                && safeScheduleFuse.appliesTo(claim.postId())) {
            String fuseCode = providerCode;
            transactionTemplate.executeWithoutResult(status ->
                    safeScheduleFuse.trip(claim.id(), claim.runAt(), claim.channelId(), fuseCode, Instant.now()));
            metrics.recordFailure(claim.network(), "safe_schedule_pause");
            return true;
        }

        if (errorClass == ErrorClass.AUTH
                || errorClass == ErrorClass.PERMANENT
                || errorClass == ErrorClass.PERMISSION) {
            ErrorClass finalClass = errorClass;
            String finalCode = errorCode;
            boolean communityOnly = "community_access".equals(finalCode) || "vk_unknown:wall.post:15".equals(finalCode);
            boolean permissionWait = !communityOnly
                    && "vk".equals(claim.network())
                    && (finalClass == ErrorClass.PERMISSION
                            || "token_scope_denied:wall".equals(finalCode)
                            || (finalCode != null && finalCode.startsWith("missing_scope:")));
            boolean storyWaiting =
                    finalClass == ErrorClass.AUTH && "story".equals(claim.contentKind()) && !vkNoPermissions;
            transactionTemplate.executeWithoutResult(status -> {
                if (storyWaiting) {
                    // BE-16 / TC-STORY-20: revoked stories scope → waiting_for_channel (retry after reconnect).
                    lifecycleJdbc.markWaitingForChannel(claim.id(), claim.runAt(), finalCode, message);
                    lifecycleJdbc.markStoryConnectionRevoked(claim.channelId());
                } else if (permissionWait) {
                    lifecycleJdbc.markWaitingPermissions(claim.id(), claim.runAt(), finalCode, human);
                    if (accountIncidents != null
                            && "vk".equals(claim.network())
                            && isWallPermissionDenial(providerMethod, providerCode, providerSubcode, finalCode)) {
                        accountIncidents.markAccountMissingRequiredScopes(
                                claim.channelId(),
                                attemptedAccount,
                                tokenVersion,
                                VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);
                    }
                } else {
                    lifecycleJdbc.markFailedPermanent(claim.id(), claim.runAt(), finalCode, human, failureMeta);
                }
                lifecycleJdbc.recordAttempt(
                        claim.id(),
                        claim.runAt(),
                        claim.attempts(),
                        startedAt,
                        Instant.now(),
                        httpStatus,
                        finalCode,
                        attemptExcerpt);
                if (vkNoPermissions) {
                    lifecycleJdbc.markChannelNoPermissions(claim.channelId(), denialMessage);
                    outboxJdbc.append(
                            "channel",
                            claim.channelId(),
                            "channel.no_permissions",
                            channelNoPermissionsPayload(claim, denialMessage));
                } else if (finalClass == ErrorClass.AUTH && !"15".equals(providerCode)) {
                    lifecycleJdbc.markChannelReauthRequired(claim.channelId());
                    outboxJdbc.append(
                            "channel",
                            claim.channelId(),
                            "channel.reauth_required",
                            "{\"workspaceId\":\""
                                    + claim.workspaceId()
                                    + "\",\"channelId\":\""
                                    + claim.channelId()
                                    + "\",\"network\":\""
                                    + claim.network()
                                    + "\",\"reason\":\""
                                    + finalCode
                                    + "\",\"publicationId\":\""
                                    + claim.id()
                                    + "\"}");
                }
                outboxJdbc.append(
                        "publication",
                        claim.id(),
                        storyWaiting
                                ? "publication.waiting_for_channel"
                                : permissionWait ? "publication.waiting_permissions" : "publication.failed",
                        PublicationFailedEvent.payload(
                                objectMapper,
                                claim.network(),
                                finalCode,
                                claim.workspaceId(),
                                claim.postId(),
                                claim.channelId(),
                                claim.id(),
                                human));
            });
            metrics.recordFailure(
                    claim.network(),
                    storyWaiting
                            ? "waiting_for_channel"
                            : permissionWait
                                    ? "waiting_permissions"
                                    : finalClass.name().toLowerCase(Locale.ROOT));
            return true;
        }

        Instant now = Instant.now();
        Duration retryAfter = social == null ? null : social.retryAfter().orElse(null);
        Instant ageBase = claim.runAt();
        if (safeScheduleFuse != null
                && "vk".equals(claim.network())
                && claim.attempts() < properties.maxAttempts()
                && PublicationBackoff.exhausted(
                        claim.attempts(), ageBase, now, properties.maxAttempts(), properties.maxAgeAfterRunAt())
                && safeScheduleFuse.appliesTo(claim.postId())) {
            ageBase = safeScheduleFuse.retryAgeBase(claim.channelId(), claim.runAt(), now);
        }
        if (vkGrabberQueueJdbc != null
                && VkGrabberQueueConfig.isGrabberVkWall(claim.network(), claim.contentKind(), claim.source())
                && claim.attempts() < properties.maxAttempts()) {
            Optional<Instant> expiresAt = vkGrabberQueueJdbc.activeReservationExpiresAt(claim.id());
            if (expiresAt.isPresent() && now.isBefore(expiresAt.get())) {
                ageBase = now;
            }
        }
        if (PublicationBackoff.exhausted(
                claim.attempts(), ageBase, now, properties.maxAttempts(), properties.maxAgeAfterRunAt())) {
            transactionTemplate.executeWithoutResult(status -> {
                String exhaustedHuman =
                        PublicationFailedEvent.russianMessage(claim.network(), "attempts_exhausted", message);
                lifecycleJdbc.markFailedPermanent(
                        claim.id(), claim.runAt(), "attempts_exhausted", exhaustedHuman, failureMeta);
                lifecycleJdbc.recordAttempt(
                        claim.id(),
                        claim.runAt(),
                        claim.attempts(),
                        startedAt,
                        Instant.now(),
                        httpStatus,
                        "attempts_exhausted",
                        attemptExcerpt);
                outboxJdbc.append(
                        "publication",
                        claim.id(),
                        "publication.failed",
                        PublicationFailedEvent.payload(
                                objectMapper,
                                claim.network(),
                                "attempts_exhausted",
                                claim.workspaceId(),
                                claim.postId(),
                                claim.channelId(),
                                claim.id(),
                                exhaustedHuman));
            });
            metrics.recordFailure(claim.network(), "attempts_exhausted");
            return true;
        }

        Instant scheduledAttempt = PublicationBackoff.nextAttemptAt(claim.attempts(), now, retryAfter);
        if (httpStatus != null && (httpStatus == 429 || httpStatus >= 500)) {
            scheduledAttempt = scheduledAttempt.plusMillis(
                    java.util.concurrent.ThreadLocalRandom.current().nextLong(0, 1000));
        }
        Instant nextAttempt = scheduledAttempt;
        String finalCode = errorCode;
        transactionTemplate.executeWithoutResult(status -> {
            lifecycleJdbc.markFailedRetryable(claim.id(), claim.runAt(), nextAttempt, finalCode, human, failureMeta);
            lifecycleJdbc.recordAttempt(
                    claim.id(),
                    claim.runAt(),
                    claim.attempts(),
                    startedAt,
                    Instant.now(),
                    httpStatus,
                    finalCode,
                    attemptExcerpt);
        });
        metrics.recordFailure(claim.network(), "retryable");
        log.info(
                "Publication {} attempt {} failed ({}) — next at {}",
                claim.id(),
                claim.attempts(),
                finalCode,
                nextAttempt);
        return true;
    }

    private void finishSuccess(
            PublicationClaim claim, PublishResult result, Instant startedAt, String path, String contentFingerprint) {
        String metaJson = successMetaJson(claim);
        String fingerprint = contentFingerprint;
        transactionTemplate.executeWithoutResult(status -> {
            lifecycleJdbc.markSucceeded(claim.id(), claim.runAt(), result.remotePostId(), result.remoteUrl(), metaJson);
            if ("grabber".equals(claim.source()) || "rss".equals(claim.source())) {
                lifecycleJdbc.markGrabberItemVkConfirmed(claim.postId());
            }
            lifecycleJdbc.recordAttempt(
                    claim.id(),
                    claim.runAt(),
                    claim.attempts(),
                    startedAt,
                    Instant.now(),
                    200,
                    path,
                    "{\"remotePostId\":\"" + result.remotePostId() + "\"}");
            scheduledActionsFactory.createAfterSuccess(claim, result.remotePostId());
            if (result.remotePostId() != null && !result.remotePostId().isBlank()) {
                String origin = "crosspost".equals(claim.source()) ? "crosspost" : "publication";
                short hop = 0;
                String rootOriginJson = null;
                if ("crosspost".equals(origin)
                        && claim.sourceRefJson() != null
                        && !claim.sourceRefJson().isBlank()) {
                    hop = 1;
                    rootOriginJson = extractRootOriginJson(claim.sourceRefJson());
                    hop = extractHop(claim.sourceRefJson(), hop);
                }
                remotePostRegistryJdbc.upsert(
                        claim.workspaceId(),
                        claim.network(),
                        claim.channelId(),
                        result.remotePostId(),
                        origin,
                        claim.id(),
                        claim.postId(),
                        rootOriginJson,
                        hop,
                        fingerprint);
                if (claim.idempotencyKey() != null && !claim.idempotencyKey().isBlank()) {
                    remotePostRegistryJdbc.consumeIntent(claim.channelId(), claim.idempotencyKey());
                }
            }
            outboxJdbc.append(
                    "publication",
                    claim.id(),
                    "publication.succeeded",
                    "{\"network\":\""
                            + claim.network()
                            + "\",\"remotePostId\":\""
                            + result.remotePostId()
                            + "\",\"workspaceId\":\""
                            + claim.workspaceId()
                            + "\",\"contentKind\":\""
                            + (claim.contentKind() == null ? "post" : claim.contentKind())
                            + "\",\"source\":\""
                            + (claim.source() == null ? "manual" : claim.source())
                            + "\"}");
        });
        metrics.recordSuccess(claim.network(), claim.runAt(), claim.contentKind());
    }

    private String contentFingerprint(PublicationClaim claim, PostVariantContent content) {
        String text = content == null || content.text() == null ? claim.contentText() : content.text();
        List<String> mediaShas = mediaSha256List(claim);
        return ContentFingerprint.fingerprint(text, mediaShas);
    }

    private String extractRootOriginJson(String sourceRefJson) {
        try {
            JsonNode root = objectMapper.readTree(sourceRefJson).path("root_origin");
            if (root.isMissingNode() || root.isNull()) {
                return null;
            }
            return objectMapper.writeValueAsString(root);
        } catch (Exception ex) {
            return null;
        }
    }

    private short extractHop(String sourceRefJson, short fallback) {
        try {
            JsonNode hop = objectMapper.readTree(sourceRefJson).path("hop");
            if (hop.isNumber()) {
                return hop.shortValue();
            }
        } catch (Exception ignored) {
            // fallback
        }
        return fallback;
    }

    private List<String> mediaSha256List(PublicationClaim claim) {
        List<UUID> mediaIds = parseMediaIds(claim.mediaIdsJson());
        if (mediaIds.isEmpty()) {
            return List.of();
        }
        List<MediaAssetLoadJdbc.MediaAssetRow> rows = mediaAssetLoadJdbc.findReady(claim.workspaceId(), mediaIds);
        List<String> shas = new ArrayList<>(rows.size());
        for (MediaAssetLoadJdbc.MediaAssetRow row : rows) {
            if (row.sha256() != null && !row.sha256().isBlank()) {
                shas.add(row.sha256());
            }
        }
        return shas;
    }

    private List<UUID> parseMediaIds(String mediaIdsJson) {
        if (mediaIdsJson == null || mediaIdsJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(mediaIdsJson);
            if (!node.isArray()) {
                return List.of();
            }
            List<UUID> ids = new ArrayList<>();
            for (JsonNode item : node) {
                String raw = item.asText(null);
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                try {
                    ids.add(UUID.fromString(raw));
                } catch (IllegalArgumentException ignored) {
                    // skip malformed id
                }
            }
            return ids;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static PostVariantContent toContent(PublicationClaim claim) {
        // Options / media are enriched in handleClaim via MediaPublishSupport (BE-23).
        return new PostVariantContent(
                claim.contentText(),
                claim.mediaKind(),
                claim.storyTtl(),
                claim.storyLinkText(),
                claim.storyLinkUrl(),
                java.util.Map.of());
    }

    /** OK Moments live ~24h regardless of selected TTL — persist effective_ttl in publication.meta. */
    private static String successMetaJson(PublicationClaim claim) {
        if (!"story".equals(claim.contentKind())) {
            return null;
        }
        String ttl = claim.storyTtl() == null || claim.storyTtl().isBlank() ? "ttl_24h" : claim.storyTtl();
        String effective = "ok".equals(claim.network()) ? "ttl_24h" : ttl;
        return "{\"contentKind\":\"story\",\"storyTtl\":\"" + ttl + "\",\"effective_ttl\":\"" + effective + "\"}";
    }

    private ErrorClass classify(Throwable error) {
        if (error instanceof CallNotPermittedException || error instanceof BulkheadFullException) {
            return ErrorClass.RETRYABLE;
        }
        if (error instanceof TimeoutException) {
            return ErrorClass.UNKNOWN_OUTCOME;
        }
        return socialAdapter.classifyError(error);
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null
                && (current instanceof java.util.concurrent.CompletionException
                        || current instanceof java.util.concurrent.ExecutionException
                        || (current instanceof RuntimeException && current.getClass() == RuntimeException.class))) {
            current = current.getCause();
        }
        return current;
    }

    private String channelNoPermissionsPayload(PublicationClaim claim, String denialMessage) {
        return PublicationFailedEvent.payload(
                objectMapper,
                claim.network(),
                "no_permissions",
                claim.workspaceId(),
                claim.postId(),
                claim.channelId(),
                claim.id(),
                denialMessage);
    }

    /**
     * Safe-queue mode enforces local waiting only and must never hand off grabber deliveries to VK
     * native deferred posting ({@code publish_date}).
     */
    static PostVariantContent stripVkPublishDate(PostVariantContent content) {
        if (content == null || content.meta() == null || content.meta().isEmpty()) {
            return content;
        }
        Object rawOptions = content.meta().get(ru.posts.social.api.PostVariantMeta.OPTIONS);
        if (!(rawOptions instanceof Map<?, ?> opts) || !opts.containsKey("vkPublishDate")) {
            return content;
        }
        Map<Object, Object> filteredOpts = new LinkedHashMap<>(opts);
        filteredOpts.remove("vkPublishDate");
        Map<String, Object> filteredMeta = new LinkedHashMap<>(content.meta());
        filteredMeta.put(ru.posts.social.api.PostVariantMeta.OPTIONS, filteredOpts);
        return content.withMeta(filteredMeta);
    }

    private boolean isVkGrabberSafeQueueEnabled(PublicationClaim claim, ChannelContext ctx) {
        if (vkGrabberQueueJdbc == null
                || ctx == null
                || ctx.socialAccountId() == null
                || !VkGrabberQueueConfig.isGrabberVkWall(claim.network(), claim.contentKind(), claim.source())) {
            return false;
        }
        return vkGrabberQueueJdbc.isModeEnabled(ctx.socialAccountId());
    }

    private void deferLimiter(PublicationClaim claim, Duration waitTime, String errorCode, String message) {
        Duration wait =
                waitTime == null || waitTime.isNegative() || waitTime.isZero() ? Duration.ofMillis(50) : waitTime;
        Instant next = Instant.now().plus(wait);
        transactionTemplate.executeWithoutResult(
                status -> lifecycleJdbc.deferWithoutAttempt(claim.id(), claim.runAt(), next, errorCode, message));
        metrics.recordFailure(claim.network(), "rate_limited");
    }

    static boolean isInternalLimiterRefusal(SocialApiException social) {
        return social != null && "local_rate_limited".equals(social.reasonCode().orElse(null));
    }

    static boolean isCommunityWallDenial(String method, String code, String message) {
        return "wall.post".equals(method)
                && VkWallPostGate.PROFILE_TYPE_ERROR.equals(code)
                && VkWallPostGate.isCommunityWallDenial(message);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private VkRejectionProbe rejectionProbe;

    private String diagnoseRejection(ChannelContext ctx, String method) {
        if (rejectionProbe != null
                && "wall.post".equals(method)
                && socialAdapter instanceof ru.posts.social.vk.VkSocialAdapter vk) {
            return rejectionProbe.inspect(ctx, vk);
        }
        return "vk_auth_unconfirmed";
    }

    static boolean isVkAuthErrorFive(Throwable error) {
        return error instanceof SocialApiException social
                && "5".equals(social.providerCode().orElse(null));
    }

    static boolean isFreshAccountToken(ChannelContext previous, ChannelContext refreshed) {
        return previous != null
                && refreshed != null
                && previous.socialAccountId() != null
                && previous.socialAccountId().equals(refreshed.socialAccountId())
                && previous.tokenVersion() != null
                && refreshed.tokenVersion() != null
                && !previous.tokenVersion().equals(refreshed.tokenVersion());
    }

    static boolean isUnconfirmedVkAuth(String network, String code, String contentKind) {
        // Story authorization has a separate channel-level recovery path (TC-STORY-20).
        return "vk".equals(network) && "5".equals(code) && !"story".equals(contentKind);
    }

    static boolean isWallPermissionDenial(String method, String code, String subcode, String reason) {
        return "wall.post".equals(method)
                && "15".equals(code)
                && "1133".equals(subcode)
                && "token_scope_denied:wall".equals(reason);
    }

    private String rateLimitKey(PublicationClaim claim) {
        if ("vk".equals(claim.network())) {
            return channelAccessResolver.rateLimitKey(claim.channelId());
        }
        return claim.channelId() == null ? "unscoped" : claim.channelId().toString();
    }

    private String failureMetaJson(
            String method,
            String providerCode,
            String subcode,
            String message,
            String reasonCode,
            Integer tokenVersion) {
        Map<String, String> meta = new LinkedHashMap<>();
        if (method != null && !method.isBlank()) {
            meta.put("vk_method", method);
        }
        if (providerCode != null && !providerCode.isBlank()) {
            meta.put("vk_error_code", providerCode);
        }
        if (message != null && !message.isBlank()) {
            meta.put("vk_error_msg", VkFailureLog.redact(message));
        }
        if (subcode != null && !subcode.isBlank()) {
            meta.put("vk_error_subcode", subcode);
        }
        if (reasonCode != null && !reasonCode.isBlank()) {
            meta.put("reason_code", reasonCode);
        }
        if (tokenVersion != null) {
            meta.put("token_version", tokenVersion.toString());
        }
        if (PublicationFailedEvent.retainsDraft(reasonCode)) {
            meta.put("draft_retained", "true");
        }
        String recommendation = PublicationFailedEvent.recommendation(reasonCode);
        if (recommendation != null) {
            meta.put("recommendation", recommendation);
        }
        if (meta.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return null;
        }
    }

    private static String excerpt(String message) {
        String safe = VkFailureLog.redact(message).replace("\"", "'");
        if (safe.length() > 400) {
            safe = safe.substring(0, 400);
        }
        return "{\"message\":\"" + safe + "\"}";
    }
}
