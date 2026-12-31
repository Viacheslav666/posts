package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.config.VkGrabberReconcileAutoConfiguration;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.Network;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PostVariantMeta;
import ru.posts.social.api.PublishReconciliation;
import ru.posts.social.api.PublishResult;
import ru.posts.social.api.SocialAdapter;

class VkGrabberUnknownOutcomeReconcilerTest {

    private static TransactionTemplate noopTx() {
        return new TransactionTemplate(new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        });
    }

    @Test
    void autoConfigurationRegistersReconcilerOnlyForVkPublisher() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VkGrabberReconcileAutoConfiguration.class))
                .withPropertyValues("posts.publisher.network=vk")
                .withBean(VkGrabberQueueJdbc.class, () -> mock(VkGrabberQueueJdbc.class))
                .withBean(SocialAdapter.class, () -> mock(SocialAdapter.class))
                .withBean(ChannelAccessResolver.class, () -> mock(ChannelAccessResolver.class))
                .withBean(PublicationLifecycleJdbc.class, () -> mock(PublicationLifecycleJdbc.class))
                .withBean(TransactionTemplate.class, VkGrabberUnknownOutcomeReconcilerTest::noopTx)
                .run(ctx -> assertThat(ctx).hasSingleBean(VkGrabberUnknownOutcomeReconciler.class));

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VkGrabberReconcileAutoConfiguration.class))
                .withPropertyValues("posts.publisher.network=telegram")
                .withBean(VkGrabberQueueJdbc.class, () -> mock(VkGrabberQueueJdbc.class))
                .withBean(SocialAdapter.class, () -> mock(SocialAdapter.class))
                .withBean(ChannelAccessResolver.class, () -> mock(ChannelAccessResolver.class))
                .withBean(PublicationLifecycleJdbc.class, () -> mock(PublicationLifecycleJdbc.class))
                .withBean(TransactionTemplate.class, VkGrabberUnknownOutcomeReconcilerTest::noopTx)
                .run(ctx -> assertThat(ctx).doesNotHaveBean(VkGrabberUnknownOutcomeReconciler.class));
    }

    @Test
    void reconcilesConfirmedNotFoundAndInconclusiveOutcomes() {
        VkGrabberQueueJdbc queueJdbc = mock(VkGrabberQueueJdbc.class);
        SocialAdapter socialAdapter = mock(SocialAdapter.class);
        ChannelAccessResolver resolver = mock(ChannelAccessResolver.class);
        PublicationLifecycleJdbc lifecycleJdbc = mock(PublicationLifecycleJdbc.class);
        Instant now = Instant.parse("2026-12-31T14:00:00Z");

        var cConfirmed = candidate("idem-confirmed", now.minusSeconds(200));
        var cNotFound = candidate("idem-notfound", now.minusSeconds(200));
        var cInconclusive = candidate("idem-inconclusive", now.minusSeconds(200));

        when(queueJdbc.findUnknownOutcomeCandidates(eq(now), any(), eq(50)))
                .thenReturn(List.of(cConfirmed, cNotFound, cInconclusive));
        ChannelContext ctx = new ChannelContext(UUID.randomUUID(), UUID.randomUUID(), "-100", "tok", Network.VK);
        when(resolver.context(any(), any(), any(), eq(Network.VK))).thenReturn(ctx);
        when(socialAdapter.reconcile(eq(ctx), eq("idem-confirmed"), any()))
                .thenReturn(
                        PublishReconciliation.confirmed(new PublishResult("vk_123", "https://vk.com/wall-100_123")));
        when(socialAdapter.reconcile(eq(ctx), eq("idem-notfound"), any())).thenReturn(PublishReconciliation.notFound());
        when(socialAdapter.reconcile(eq(ctx), eq("idem-inconclusive"), any()))
                .thenReturn(PublishReconciliation.inconclusive());
        when(queueJdbc.releaseUnknownOutcomeAndReplan(
                        eq(cNotFound.socialAccountId()),
                        eq(cNotFound.publicationId()),
                        eq(cNotFound.publicationRunAt()),
                        eq(now),
                        any()))
                .thenReturn(Optional.of(now.plusSeconds(240)));

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        VkGrabberUnknownOutcomeReconciler reconciler = new VkGrabberUnknownOutcomeReconciler(
                queueJdbc, provider(socialAdapter), resolver, lifecycleJdbc, noopTx(), new ObjectMapper(), registry);
        reconciler.setRandom(new Random(7L));

        var summary = reconciler.reconcilePending(now);
        assertThat(summary.scanned()).isEqualTo(3);
        assertThat(summary.confirmed()).isEqualTo(1);
        assertThat(summary.replanned()).isEqualTo(1);
        assertThat(summary.inconclusive()).isEqualTo(1);

        verify(queueJdbc).recordSendSuccessByPublication(cConfirmed.publicationId(), "vk_123", now);
        verify(lifecycleJdbc)
                .markSucceeded(
                        cConfirmed.publicationId(),
                        cConfirmed.publicationRunAt(),
                        "vk_123",
                        "https://vk.com/wall-100_123",
                        null);
        verify(lifecycleJdbc).markGrabberItemVkConfirmed(cConfirmed.postId());

        verify(queueJdbc)
                .releaseUnknownOutcomeAndReplan(
                        eq(cNotFound.socialAccountId()),
                        eq(cNotFound.publicationId()),
                        eq(cNotFound.publicationRunAt()),
                        eq(now),
                        any());
        // Inconclusive must never release or mark succeeded
        verify(queueJdbc, never())
                .releaseUnknownOutcomeAndReplan(
                        eq(cInconclusive.socialAccountId()), eq(cInconclusive.publicationId()), any(), any(), any());
        verify(lifecycleJdbc, never()).markSucceeded(eq(cInconclusive.publicationId()), any(), any(), any(), any());
    }

    @Test
    void stripVkPublishDateRemovesOnlyPublishDateAndPreservesOtherOptions() {
        PostVariantContent withDate = new PostVariantContent(
                "hello",
                null,
                null,
                null,
                null,
                Map.of(PostVariantMeta.OPTIONS, Map.of("vkPublishDate", 1767200000L, "grabberTargetMode", "wall")));

        PostVariantContent stripped = PublicationProcessor.stripVkPublishDate(withDate);
        @SuppressWarnings("unchecked")
        Map<String, Object> opts = (Map<String, Object>) stripped.meta().get(PostVariantMeta.OPTIONS);
        assertThat(opts).doesNotContainKey("vkPublishDate").containsEntry("grabberTargetMode", "wall");
    }

    private static VkGrabberQueueJdbc.UnknownOutcomeCandidate candidate(String idem, Instant unknownSince) {
        return new VkGrabberQueueJdbc.UnknownOutcomeCandidate(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                unknownSince.minusSeconds(60),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "-100",
                idem,
                "post text",
                "{}",
                unknownSince);
    }

    @SuppressWarnings("unchecked")
    static ObjectProvider<SocialAdapter> provider(SocialAdapter adapter) {
        ObjectProvider<SocialAdapter> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(adapter);
        return provider;
    }
}
