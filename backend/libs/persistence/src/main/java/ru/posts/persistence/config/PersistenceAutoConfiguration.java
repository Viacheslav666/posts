package ru.posts.persistence.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import ru.posts.persistence.jdbc.AccountMediaCacheJdbc;
import ru.posts.persistence.jdbc.AnalyticsPostsAggJdbc;
import ru.posts.persistence.jdbc.AntispamLogJdbc;
import ru.posts.persistence.jdbc.AutomationRuleClaimJdbc;
import ru.posts.persistence.jdbc.ChannelMediaCacheJdbc;
import ru.posts.persistence.jdbc.DailyBillingJdbc;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;
import ru.posts.persistence.jdbc.MediaAssetLoadJdbc;
import ru.posts.persistence.jdbc.OrdInnMemoryJdbc;
import ru.posts.persistence.jdbc.OrdMarkedPostRegistryJdbc;
import ru.posts.persistence.jdbc.OutboxJdbc;
import ru.posts.persistence.jdbc.OutboxRelayJdbc;
import ru.posts.persistence.jdbc.PublicationDispatcherJdbc;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.jdbc.RemotePostRegistryJdbc;
import ru.posts.persistence.jdbc.ScheduledActionDispatcherJdbc;
import ru.posts.persistence.jdbc.ScheduledActionLifecycleJdbc;
import ru.posts.persistence.jdbc.SocialRemoteActionDispatcherJdbc;
import ru.posts.persistence.jdbc.SocialRemoteActionLifecycleJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.jdbc.WalletLedgerJdbc;
import ru.posts.persistence.service.RemoteActionService;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

/**
 * Registers hot-path JDBC beans. Entity/repository discovery is handled by the consuming app via
 * {@code @SpringBootApplication(scanBasePackages = "ru.posts")} / {@code AutoConfigurationPackages}.
 */
@AutoConfiguration(after = DataSourceAutoConfiguration.class)
@ConditionalOnClass(JpaRepository.class)
@ConditionalOnBean(DataSource.class)
public class PersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(PublicationDispatcherJdbc.class)
    PublicationDispatcherJdbc publicationDispatcherJdbc(DataSource dataSource) {
        return new PublicationDispatcherJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(PublicationLifecycleJdbc.class)
    PublicationLifecycleJdbc publicationLifecycleJdbc(DataSource dataSource) {
        return new PublicationLifecycleJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledActionDispatcherJdbc.class)
    ScheduledActionDispatcherJdbc scheduledActionDispatcherJdbc(DataSource dataSource) {
        return new ScheduledActionDispatcherJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledActionLifecycleJdbc.class)
    ScheduledActionLifecycleJdbc scheduledActionLifecycleJdbc(DataSource dataSource) {
        return new ScheduledActionLifecycleJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(OutboxJdbc.class)
    OutboxJdbc outboxJdbc(DataSource dataSource) {
        return new OutboxJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(OutboxRelayJdbc.class)
    OutboxRelayJdbc outboxRelayJdbc(DataSource dataSource) {
        return new OutboxRelayJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(AutomationRuleClaimJdbc.class)
    AutomationRuleClaimJdbc automationRuleClaimJdbc(
            DataSource dataSource,
            @org.springframework.beans.factory.annotation.Value("${posts.grabber.multi-target-enabled:false}")
                    boolean multi) {
        return new AutomationRuleClaimJdbc(JdbcClient.create(dataSource), multi);
    }

    @Bean
    @ConditionalOnMissingBean(GrabberRunQueueJdbc.class)
    GrabberRunQueueJdbc grabberRunQueueJdbc(
            DataSource dataSource,
            PlatformTransactionManager transactionManager,
            AutomationRuleClaimJdbc automationRuleClaimJdbc) {
        return new GrabberRunQueueJdbc(JdbcClient.create(dataSource), transactionManager, automationRuleClaimJdbc);
    }

    @Bean
    @ConditionalOnMissingBean(ChannelMediaCacheJdbc.class)
    ChannelMediaCacheJdbc channelMediaCacheJdbc(DataSource dataSource) {
        return new ChannelMediaCacheJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(AccountMediaCacheJdbc.class)
    AccountMediaCacheJdbc accountMediaCacheJdbc(DataSource dataSource) {
        return new AccountMediaCacheJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(MediaAssetLoadJdbc.class)
    MediaAssetLoadJdbc mediaAssetLoadJdbc(DataSource dataSource) {
        return new MediaAssetLoadJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(WalletLedgerJdbc.class)
    WalletLedgerJdbc walletLedgerJdbc(DataSource dataSource) {
        return new WalletLedgerJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(DailyBillingJdbc.class)
    DailyBillingJdbc dailyBillingJdbc(DataSource dataSource, WalletLedgerJdbc walletLedgerJdbc) {
        return new DailyBillingJdbc(JdbcClient.create(dataSource), walletLedgerJdbc);
    }

    @Bean
    @ConditionalOnMissingBean(AnalyticsPostsAggJdbc.class)
    AnalyticsPostsAggJdbc analyticsPostsAggJdbc(DataSource dataSource, ObjectProvider<ObjectMapper> objectMapper) {
        return new AnalyticsPostsAggJdbc(JdbcClient.create(dataSource), objectMapper.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    @ConditionalOnMissingBean(SocialRemoteActionDispatcherJdbc.class)
    SocialRemoteActionDispatcherJdbc socialRemoteActionDispatcherJdbc(DataSource dataSource) {
        return new SocialRemoteActionDispatcherJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(SocialRemoteActionLifecycleJdbc.class)
    SocialRemoteActionLifecycleJdbc socialRemoteActionLifecycleJdbc(DataSource dataSource) {
        return new SocialRemoteActionLifecycleJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(RemotePostRegistryJdbc.class)
    RemotePostRegistryJdbc remotePostRegistryJdbc(DataSource dataSource) {
        return new RemotePostRegistryJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(RemoteActionService.class)
    RemoteActionService remoteActionService(SocialRemoteActionLifecycleJdbc socialRemoteActionLifecycleJdbc) {
        return new RemoteActionService(socialRemoteActionLifecycleJdbc);
    }

    @Bean
    @ConditionalOnMissingBean(AntispamLogJdbc.class)
    AntispamLogJdbc antispamLogJdbc(JdbcTemplate jdbcTemplate, ObjectProvider<ObjectMapper> objectMapper) {
        return new AntispamLogJdbc(jdbcTemplate, objectMapper.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    @ConditionalOnMissingBean(VkAccountIncidentJdbc.class)
    VkAccountIncidentJdbc vkAccountIncidentJdbc(
            DataSource dataSource, org.springframework.core.env.Environment environment) {
        java.time.Duration threshold = environment.getProperty(
                "posts.vk.overdue-waiting-permissions-threshold",
                java.time.Duration.class,
                VkAccountIncidentJdbc.DEFAULT_OVERDUE_WAITING_PERMISSIONS_THRESHOLD);
        return new VkAccountIncidentJdbc(JdbcClient.create(dataSource), threshold);
    }

    @Bean
    @ConditionalOnMissingBean(VkGrabberQueueJdbc.class)
    VkGrabberQueueJdbc vkGrabberQueueJdbc(DataSource dataSource) {
        return new VkGrabberQueueJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(OrdMarkedPostRegistryJdbc.class)
    OrdMarkedPostRegistryJdbc ordMarkedPostRegistryJdbc(DataSource dataSource) {
        return new OrdMarkedPostRegistryJdbc(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean(OrdInnMemoryJdbc.class)
    OrdInnMemoryJdbc ordInnMemoryJdbc(org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {
        return new OrdInnMemoryJdbc(jdbcTemplate);
    }
}
