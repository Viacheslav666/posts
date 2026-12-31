package ru.posts.publisher.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.Network;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PostVariantMeta;
import ru.posts.social.api.PublishReconciliation;
import ru.posts.social.api.SocialAdapter;

/**
 * Queue-side reconciliation job for VK grabber safe-queue {@code unknown_outcome} reservations.
 *
 * <p>Uses the same {@link SocialAdapter#reconcile} mechanism as {@link PublicationProcessor}:
 * <ul>
 *   <li>{@code CONFIRMED}: marks reservation {@code consumed} with {@code remote_post_id} and
 *       marks the publication succeeded.
 *   <li>{@code NOT_FOUND} (after {@code reconcileDelay}): releases {@code unknown_outcome} and
 *       replans the delivery to a new future slot (never immediate resend, never burns attempts).
 *   <li>{@code INCONCLUSIVE}: keeps {@code unknown_outcome} so the stuck-alert job surfaces it
 *       without resending.
 * </ul>
 *
 * <p>Registered as a {@code @Bean} via {@link ru.posts.publisher.config.VkGrabberReconcileAutoConfiguration}
 * (not {@code @ConditionalOnBean} on a component-scanned {@code @Component}; see #190).
 */
public class VkGrabberUnknownOutcomeReconciler {

    private static final Logger log = LoggerFactory.getLogger(VkGrabberUnknownOutcomeReconciler.class);

    private final VkGrabberQueueJdbc queueJdbc;
    private final ObjectProvider<SocialAdapter> socialAdapter;
    private final ChannelAccessResolver channelAccessResolver;
    private final PublicationLifecycleJdbc lifecycleJdbc;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Counter confirmedCounter;
    private final Counter replannedCounter;
    private final Counter inconclusiveCounter;
    private Clock clock = Clock.systemUTC();
    private Random random = ThreadLocalRandom.current();

    @Value("${posts.vk.grabber-unknown-outcome-reconcile-interval-ms:60000}")
    private long intervalMs = 60_000L;

    @Value("${posts.vk.grabber-unknown-outcome-reconcile-delay:PT2M}")
    private String reconcileDelayIso = "PT2M";

    @Value("${posts.vk.grabber-unknown-outcome-reconcile-batch-size:50}")
    private int batchSize = 50;

    public VkGrabberUnknownOutcomeReconciler(
            VkGrabberQueueJdbc queueJdbc,
            ObjectProvider<SocialAdapter> socialAdapter,
            ChannelAccessResolver channelAccessResolver,
            PublicationLifecycleJdbc lifecycleJdbc,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.queueJdbc = queueJdbc;
        this.socialAdapter = socialAdapter;
        this.channelAccessResolver = channelAccessResolver;
        this.lifecycleJdbc = lifecycleJdbc;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.confirmedCounter = meterRegistry == null
                ? null
                : Counter.builder("posts.vk.grabber.safe_queue.unknown_outcome_reconciled")
                        .tag("outcome", "confirmed")
                        .register(meterRegistry);
        this.replannedCounter = meterRegistry == null
                ? null
                : Counter.builder("posts.vk.grabber.safe_queue.unknown_outcome_reconciled")
                        .tag("outcome", "replanned")
                        .register(meterRegistry);
        this.inconclusiveCounter = meterRegistry == null
                ? null
                : Counter.builder("posts.vk.grabber.safe_queue.unknown_outcome_reconciled")
                        .tag("outcome", "inconclusive")
                        .register(meterRegistry);
    }

    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void setRandom(Random random) {
        this.random = random == null ? ThreadLocalRandom.current() : random;
    }

    public void setReconcileDelayIso(String reconcileDelayIso) {
        this.reconcileDelayIso = reconcileDelayIso;
    }

    Duration resolveReconcileDelay() {
        try {
            Duration parsed = Duration.parse(reconcileDelayIso);
            if (!parsed.isNegative()) {
                return parsed;
            }
        } catch (RuntimeException ignored) {
            // fallback
        }
        return VkGrabberQueueConfig.DEFAULT_UNKNOWN_OUTCOME_RECONCILE_DELAY;
    }

    public boolean hasSocialAdapter() {
        return socialAdapter.getIfAvailable() != null;
    }

    @PostConstruct
    void logEnabled() {
        if (!hasSocialAdapter()) {
            // Disabled line is written by VkGrabberReconcileStartupLogger.
            return;
        }
        log.info(
                "vk.publisher.job.enabled job=vk.grabber.unknown_outcome_reconcile intervalMs={} reconcileDelay={} batchSize={}",
                intervalMs,
                resolveReconcileDelay(),
                batchSize);
    }

    @Scheduled(fixedDelayString = "${posts.vk.grabber-unknown-outcome-reconcile-interval-ms:60000}")
    public void reconcileScheduled() {
        reconcilePending(clock.instant());
    }

    public ReconcileSummary reconcilePending(Instant now) {
        if (!hasSocialAdapter()) {
            return new ReconcileSummary(0, 0, 0, 0);
        }
        Instant clockNow = now == null ? clock.instant() : now;
        List<VkGrabberQueueJdbc.UnknownOutcomeCandidate> candidates =
                queueJdbc.findUnknownOutcomeCandidates(clockNow, resolveReconcileDelay(), batchSize);
        int confirmed = 0;
        int replanned = 0;
        int inconclusive = 0;

        for (VkGrabberQueueJdbc.UnknownOutcomeCandidate candidate : candidates) {
            PublishReconciliation rec = reconcileCandidate(candidate);
            if (rec != null && rec.status() == PublishReconciliation.Status.CONFIRMED && rec.result() != null) {
                transactionTemplate.executeWithoutResult(status -> {
                    queueJdbc.recordSendSuccessByPublication(
                            candidate.publicationId(), rec.result().remotePostId(), clockNow);
                    lifecycleJdbc.markSucceeded(
                            candidate.publicationId(),
                            candidate.publicationRunAt(),
                            rec.result().remotePostId(),
                            rec.result().remoteUrl(),
                            null);
                    lifecycleJdbc.markGrabberItemVkConfirmed(candidate.postId());
                });
                confirmed++;
                if (confirmedCounter != null) {
                    confirmedCounter.increment();
                }
                log.info(
                        "vk.grabber.safe_queue.unknown_outcome_confirmed publicationId={} remotePostId={}",
                        candidate.publicationId(),
                        rec.result().remotePostId());
            } else if (rec != null && rec.status() == PublishReconciliation.Status.NOT_FOUND) {
                var newSlot = queueJdbc.releaseUnknownOutcomeAndReplan(
                        candidate.socialAccountId(),
                        candidate.publicationId(),
                        candidate.publicationRunAt(),
                        clockNow,
                        random);
                if (newSlot.isPresent()) {
                    replanned++;
                    if (replannedCounter != null) {
                        replannedCounter.increment();
                    }
                    log.info(
                            "vk.grabber.safe_queue.unknown_outcome_replanned publicationId={} newSlotAt={}",
                            candidate.publicationId(),
                            newSlot.get());
                }
            } else {
                inconclusive++;
                if (inconclusiveCounter != null) {
                    inconclusiveCounter.increment();
                }
            }
        }
        return new ReconcileSummary(candidates.size(), confirmed, replanned, inconclusive);
    }

    private PublishReconciliation reconcileCandidate(VkGrabberQueueJdbc.UnknownOutcomeCandidate candidate) {
        try {
            ChannelContext ctx = channelAccessResolver.context(
                    candidate.workspaceId(), candidate.channelId(), candidate.externalChannelId(), Network.VK);
            Map<String, Object> meta = parseOptionsMeta(candidate.optionsJson());
            PostVariantContent content = new PostVariantContent(candidate.contentText(), null, null, null, null, meta);
            SocialAdapter adapter = socialAdapter.getIfAvailable();
            if (adapter == null) {
                return PublishReconciliation.inconclusive();
            }
            return adapter.reconcile(ctx, candidate.idempotencyKey(), content);
        } catch (RuntimeException ex) {
            log.warn(
                    "vk.grabber.safe_queue.unknown_outcome_reconcile_error publicationId={} error={}",
                    candidate.publicationId(),
                    ex.toString());
            return PublishReconciliation.inconclusive();
        }
    }

    private Map<String, Object> parseOptionsMeta(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> opts = objectMapper.readValue(optionsJson, new TypeReference<Map<String, Object>>() {});
            if (opts == null || opts.isEmpty()) {
                return Map.of();
            }
            return Map.of(PostVariantMeta.OPTIONS, opts);
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    public record ReconcileSummary(int scanned, int confirmed, int replanned, int inconclusive) {}
}
