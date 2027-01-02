package ru.posts.scheduler.vk;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import ru.posts.persistence.config.PersistenceAutoConfiguration;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.security.oauth.VkIdTokenRefreshConfiguration;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

/**
 * Registers the VK scheduler jobs after auto-configurations have registered their beans.
 *
 * <p>{@code @ConditionalOnBean} on a component-scanned {@code @Component} is evaluated before
 * auto-configurations run, so a scanned scheduler guarded by
 * {@code @ConditionalOnBean(VkIdUserTokenRefresher.class)} was silently never created: the refresher
 * comes from {@link VkIdTokenRefreshConfiguration}. Declaring the jobs here, after that
 * auto-configuration, makes the condition see the refresher.
 */
@AutoConfiguration
@AutoConfigureAfter({PersistenceAutoConfiguration.class, VkIdTokenRefreshConfiguration.class})
public class VkSchedulerAutoConfiguration {

    /**
     * Proactive background refresh. Off unless explicitly enabled: this bean was never created on prod
     * (see class javadoc), so switching it on would start rotating single-use refresh tokens for every
     * VK account ahead of expiry, and VK ID currently sometimes returns narrowed scopes on refresh.
     */
    @Bean
    @ConditionalOnBean(VkIdUserTokenRefresher.class)
    @ConditionalOnProperty(name = "posts.vk.token-refresh-scheduler.enabled", havingValue = "true")
    VkTokenRefreshScheduler vkTokenRefreshScheduler(
            SocialAccountRepository accounts, VkIdUserTokenRefresher refresher) {
        return new VkTokenRefreshScheduler(accounts, refresher);
    }

    /** Narrowed-refresh retries (#189). On by default. */
    @Bean
    @ConditionalOnBean(VkIdUserTokenRefresher.class)
    @ConditionalOnProperty(
            name = "posts.vk.narrowed-refresh-retry-scheduler.enabled",
            havingValue = "true",
            matchIfMissing = true)
    VkNarrowedRefreshRetryScheduler vkNarrowedRefreshRetryScheduler(
            SocialAccountRepository accounts, VkIdUserTokenRefresher refresher) {
        return new VkNarrowedRefreshRetryScheduler(accounts, refresher);
    }

    /** VK grabber safe-queue freshness expiry & stuck unknown_outcome maintenance (PR-2). */
    @Bean
    @ConditionalOnBean(VkGrabberQueueJdbc.class)
    @ConditionalOnProperty(
            name = "posts.vk.grabber-safe-queue-maintenance.enabled",
            havingValue = "true",
            matchIfMissing = true)
    VkGrabberSafeQueueScheduler vkGrabberSafeQueueScheduler(
            VkGrabberQueueJdbc queueJdbc, ObjectProvider<MeterRegistry> meterRegistry) {
        return new VkGrabberSafeQueueScheduler(queueJdbc, meterRegistry.getIfAvailable());
    }
}
