package ru.posts.publisher.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.persistence.config.PersistenceAutoConfiguration;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.service.VkGrabberUnknownOutcomeReconciler;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.max.config.MaxSocialAutoConfiguration;
import ru.posts.social.ok.config.OkSocialAutoConfiguration;
import ru.posts.social.telegram.config.TelegramSocialAutoConfiguration;
import ru.posts.social.vk.config.VkSocialAutoConfiguration;

/**
 * Registers the VK grabber safe-queue {@code unknown_outcome} reconciler after persistence
 * auto-configuration has registered {@link VkGrabberQueueJdbc}.
 *
 * <p>Follows the {@code VkSchedulerAutoConfiguration} (#190) pattern: {@code @Bean} inside an
 * ordered {@code @AutoConfiguration} rather than {@code @ConditionalOnBean} on a scanned
 * {@code @Component}.
 *
 * <p>{@link SocialAdapter} is deliberately not part of any {@code @ConditionalOnBean}: it is
 * registered by the social auto-configurations ({@link VkSocialAutoConfiguration} and siblings),
 * which sort after this class ({@code ru.posts.publisher} &lt; {@code ru.posts.social}), so the
 * condition would never see it and the reconciler would silently never be created. It is resolved
 * through an {@link ObjectProvider} when the bean is instantiated, after every bean definition is
 * registered. {@link AutoConfigureAfter} on the social auto-configurations is kept as a second guard.
 */
@AutoConfiguration
@AutoConfigureAfter({
    PersistenceAutoConfiguration.class,
    VkSocialAutoConfiguration.class,
    OkSocialAutoConfiguration.class,
    MaxSocialAutoConfiguration.class,
    TelegramSocialAutoConfiguration.class
})
@EnableScheduling
public class VkGrabberReconcileAutoConfiguration {

    static final String JOB_NAME = "vk.grabber.unknown_outcome_reconcile";
    static final String ENABLED_PROPERTY = "posts.vk.grabber-unknown-outcome-reconcile.enabled";

    @Bean
    @ConditionalOnProperty(name = "posts.publisher.network", havingValue = "vk")
    @ConditionalOnProperty(name = ENABLED_PROPERTY, havingValue = "true", matchIfMissing = true)
    @ConditionalOnBean({
        VkGrabberQueueJdbc.class,
        ChannelAccessResolver.class,
        PublicationLifecycleJdbc.class,
        TransactionTemplate.class
    })
    VkGrabberUnknownOutcomeReconciler vkGrabberUnknownOutcomeReconciler(
            VkGrabberQueueJdbc queueJdbc,
            ObjectProvider<SocialAdapter> socialAdapter,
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

    /** Logs {@code vk.publisher.job.disabled} with the reason when the reconciler was not registered. */
    @Bean
    VkGrabberReconcileStartupLogger vkGrabberReconcileStartupLogger(
            ObjectProvider<VkGrabberUnknownOutcomeReconciler> reconciler, Environment environment) {
        return new VkGrabberReconcileStartupLogger(reconciler, environment);
    }

    static final class VkGrabberReconcileStartupLogger {

        private static final Logger log = LoggerFactory.getLogger(VkGrabberReconcileStartupLogger.class);

        private final ObjectProvider<VkGrabberUnknownOutcomeReconciler> reconciler;
        private final Environment environment;

        VkGrabberReconcileStartupLogger(
                ObjectProvider<VkGrabberUnknownOutcomeReconciler> reconciler, Environment environment) {
            this.reconciler = reconciler;
            this.environment = environment;
        }

        @EventListener(ApplicationReadyEvent.class)
        void logIfDisabled() {
            VkGrabberUnknownOutcomeReconciler job = reconciler.getIfAvailable();
            if (job != null && job.hasSocialAdapter()) {
                return;
            }
            log.info("vk.publisher.job.disabled job={} reason={}", JOB_NAME, disabledReason(job));
        }

        private String disabledReason(VkGrabberUnknownOutcomeReconciler job) {
            if (job != null) {
                return "SocialAdapter absent";
            }
            String network = environment.getProperty("posts.publisher.network", "");
            if (!"vk".equals(network)) {
                return "posts.publisher.network=" + (network.isEmpty() ? "<unset>" : network) + " (not vk)";
            }
            if (!environment.getProperty(ENABLED_PROPERTY, Boolean.class, true)) {
                return ENABLED_PROPERTY + "=false";
            }
            return "required bean absent (VkGrabberQueueJdbc, ChannelAccessResolver, PublicationLifecycleJdbc or TransactionTemplate)";
        }
    }
}
