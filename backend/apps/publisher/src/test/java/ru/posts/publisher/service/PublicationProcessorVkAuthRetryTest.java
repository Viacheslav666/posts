package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.timelimiter.TimeLimiter;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.persistence.jdbc.MediaAssetLoadJdbc;
import ru.posts.persistence.jdbc.OutboxJdbc;
import ru.posts.persistence.jdbc.PublicationClaim;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.jdbc.RemotePostRegistryJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.config.PublisherProperties;
import ru.posts.publisher.media.MediaPublishSupport;
import ru.posts.publisher.metrics.PublicationMetrics;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.ratelimit.VkAccountPublishLimiter;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.PublishResult;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.api.SocialApiException;

class PublicationProcessorVkAuthRetryTest {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void vkError5RetriesOnceWhenTokenVersionChangedForSameAccount() {
        UUID pubId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID postId = UUID.randomUUID();
        UUID channelId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        PublicationClaim claim = vkClaim(pubId, workspaceId, postId, channelId);

        ChannelContext oldCtx = vkContext(workspaceId, channelId, accountId, "old-token", 10);
        ChannelContext freshCtx = vkContext(workspaceId, channelId, accountId, "fresh-token", 11);

        SocialAdapter adapter = mock(SocialAdapter.class);
        ChannelAccessResolver resolver = mock(ChannelAccessResolver.class);
        PublicationLifecycleJdbc lifecycle = mock(PublicationLifecycleJdbc.class);
        when(lifecycle.claimQueued(eq(pubId), any(), any())).thenReturn(Optional.of(claim));
        when(resolver.context(workspaceId, channelId, "-1001", Network.VK)).thenReturn(oldCtx, freshCtx);
        when(resolver.publishGate(channelId))
                .thenReturn(new ChannelAccessResolver.PublishGate(accountId, false, true, false, "ACTIVE", Set.of()));
        when(resolver.rateLimitKey(channelId)).thenReturn(accountId.toString());

        when(adapter.publish(eq(oldCtx), any(), eq(claim.idempotencyKey())))
                .thenThrow(new SocialApiException(
                        ErrorClass.AUTH, "User authorization failed", 200, null, null, "5", "wall.post", null, null));
        when(adapter.publish(eq(freshCtx), any(), eq(claim.idempotencyKey())))
                .thenReturn(new PublishResult("vk-post-42", "https://vk.com/wall-1001_42"));

        PublicationProcessor processor = processor(lifecycle, adapter, resolver);

        assertThat(processor.process(pubId)).isTrue();
        verify(resolver, times(2)).context(workspaceId, channelId, "-1001", Network.VK);
        verify(adapter).publish(eq(oldCtx), any(), eq(claim.idempotencyKey()));
        verify(adapter).publish(eq(freshCtx), any(), eq(claim.idempotencyKey()));
        verify(lifecycle)
                .markSucceeded(
                        eq(pubId), eq(claim.runAt()), eq("vk-post-42"), eq("https://vk.com/wall-1001_42"), any());
    }

    @Test
    void vkError5DoesNotRetryWhenTokenVersionUnchanged() {
        UUID pubId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID postId = UUID.randomUUID();
        UUID channelId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        PublicationClaim claim = vkClaim(pubId, workspaceId, postId, channelId);

        ChannelContext sameCtx = vkContext(workspaceId, channelId, accountId, "same-token", 10);

        SocialAdapter adapter = mock(SocialAdapter.class);
        ChannelAccessResolver resolver = mock(ChannelAccessResolver.class);
        PublicationLifecycleJdbc lifecycle = mock(PublicationLifecycleJdbc.class);
        when(lifecycle.claimQueued(eq(pubId), any(), any())).thenReturn(Optional.of(claim));
        when(resolver.context(workspaceId, channelId, "-1001", Network.VK)).thenReturn(sameCtx, sameCtx);
        when(resolver.publishGate(channelId))
                .thenReturn(new ChannelAccessResolver.PublishGate(accountId, false, true, false, "ACTIVE", Set.of()));
        when(resolver.rateLimitKey(channelId)).thenReturn(accountId.toString());

        SocialApiException err5 = new SocialApiException(
                ErrorClass.AUTH, "User authorization failed", 200, null, null, "5", "wall.post", null, null);
        when(adapter.publish(eq(sameCtx), any(), eq(claim.idempotencyKey()))).thenThrow(err5);
        when(adapter.classifyError(err5)).thenReturn(ErrorClass.AUTH);

        PublicationProcessor processor = processor(lifecycle, adapter, resolver);

        assertThat(processor.process(pubId)).isTrue();
        verify(resolver, times(2)).context(workspaceId, channelId, "-1001", Network.VK);
        verify(adapter, times(1)).publish(eq(sameCtx), any(), eq(claim.idempotencyKey()));
        verify(lifecycle).markWaitingPermissions(eq(pubId), eq(claim.runAt()), eq("vk_auth_unconfirmed"), any());
    }

    @Test
    void isFreshAccountTokenEnforcesPerAccountIsolation() {
        UUID ws = UUID.randomUUID();
        UUID ch = UUID.randomUUID();
        UUID acc1 = UUID.randomUUID();
        UUID acc2 = UUID.randomUUID();
        ChannelContext a1v1 = vkContext(ws, ch, acc1, "t1", 1);
        ChannelContext a1v2 = vkContext(ws, ch, acc1, "t2", 2);
        ChannelContext a2v2 = vkContext(ws, ch, acc2, "t2", 2);

        assertThat(PublicationProcessor.isFreshAccountToken(a1v1, a1v2)).isTrue();
        assertThat(PublicationProcessor.isFreshAccountToken(a1v1, a1v1)).isFalse();
        assertThat(PublicationProcessor.isFreshAccountToken(a1v1, a2v2)).isFalse();
    }

    private PublicationProcessor processor(
            PublicationLifecycleJdbc lifecycle, SocialAdapter adapter, ChannelAccessResolver resolver) {
        OutboxJdbc outbox = mock(OutboxJdbc.class);
        RemotePostRegistryJdbc registry = mock(RemotePostRegistryJdbc.class);
        MediaAssetLoadJdbc mediaLoad = mock(MediaAssetLoadJdbc.class);
        ScheduledActionsFactory actionsFactory = mock(ScheduledActionsFactory.class);
        SocialRateLimiter rateLimiter = mock(SocialRateLimiter.class);
        VkAccountPublishLimiter vkLimiter = mock(VkAccountPublishLimiter.class);
        when(vkLimiter.tryAcquire(any())).thenReturn(RateLimitDecision.allow());
        MediaPublishSupport mediaSupport = mock(MediaPublishSupport.class);
        when(mediaSupport.withOptionsMeta(any(), any())).thenAnswer(inv -> inv.getArgument(1));
        when(mediaSupport.enrichDetailed(any(), any(), any(), any(), anyBoolean(), any()))
                .thenAnswer(inv -> new MediaPublishSupport.EnrichResult(inv.getArgument(1), false));
        PublicationMetrics metrics = mock(PublicationMetrics.class);
        VkAccountIncidentJdbc incidents = mock(VkAccountIncidentJdbc.class);

        TransactionTemplate tx = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };

        PublisherProperties props = new PublisherProperties();
        props.setNetwork("vk");
        props.setPodName("pod-1");

        return new PublicationProcessor(
                lifecycle,
                outbox,
                registry,
                mediaLoad,
                actionsFactory,
                adapter,
                rateLimiter,
                CircuitBreaker.ofDefaults("vk-test"),
                TimeLimiter.ofDefaults(),
                Bulkhead.ofDefaults("vk-test"),
                executor,
                tx,
                props,
                metrics,
                List.of(),
                mediaSupport,
                resolver,
                new ObjectMapper(),
                vkLimiter,
                incidents);
    }

    private static PublicationClaim vkClaim(UUID pubId, UUID workspaceId, UUID postId, UUID channelId) {
        return new PublicationClaim(
                pubId,
                Instant.parse("2026-12-30T10:00:00Z"),
                workspaceId,
                postId,
                UUID.randomUUID(),
                channelId,
                "vk",
                "idem-1",
                "-1001",
                "hello world",
                null,
                1,
                "post",
                null,
                false,
                "manual",
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private static ChannelContext vkContext(
            UUID workspaceId, UUID channelId, UUID accountId, String token, int tokenVersion) {
        return new ChannelContext(
                workspaceId,
                channelId,
                "-1001",
                token,
                Network.VK,
                null,
                "group",
                "active",
                accountId,
                Set.of("groups", "wall", "photos", "video", "docs"),
                tokenVersion);
    }
}
