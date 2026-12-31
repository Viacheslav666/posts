package ru.posts.publisher.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.persistence.config.PersistenceAutoConfiguration;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.service.VkGrabberUnknownOutcomeReconciler;
import ru.posts.social.api.SocialAdapter;

/**
 * Registers the VK grabber safe-queue {@code unknown_outcome} reconciler after persistence
 * auto-configuration has registered {@link VkGrabberQueueJdbc}.
 *
 * <p>Follows the {@code VkSchedulerAutoConfiguration} (#190) pattern: {@code @Bean} inside an
 * ordered {@code @AutoConfiguration} rather than {@code @ConditionalOnBean} on a scanned
 * {@code @Component}.
 */
@AutoConfiguration
@AutoConfigureAfter(PersistenceAutoConfiguration.class)
@EnableScheduling
public class VkGrabberReconcileAutoConfiguration {

    @Bean
    @ConditionalOnProperty(name = "posts.publisher.network", havingValue = "vk")
    @ConditionalOnProperty(
            name = "posts.vk.grabber-unknown-outcome-reconcile.enabled",
            havingValue = "true",
            matchIfMissing = true)
    @ConditionalOnBean({
        VkGrabberQueueJdbc.class,
        SocialAdapter.class,
        ChannelAccessResolver.class,
        PublicationLifecycleJdbc.class,
        TransactionTemplate.class
    })
    VkGrabberUnknownOutcomeReconciler vkGrabberUnknownOutcomeReconciler(
            VkGrabberQueueJdbc queueJdbc,
            SocialAdapter socialAdapter,
            ChannelAccessResolver channelAccessResolver,
            PublicationLifecycleJdbc lifecycleJdbc,
            TransactionTemplate transactionTemplate,
            ObjectProvider<ObjectMapper> objectMapper,
            ObjectProvider<MeterRegistry> meterRegistry) {
        return new VkGrabberUnknownOutcomeReconciler(
                queueJdbc,
                socialAdapter,
                channelAccessResolver,
                lifecycleJdbc,
                transactionTemplate,
                objectMapper.getIfAvailable(ObjectMapper::new),
                meterRegistry.getIfAvailable());
    }
}
