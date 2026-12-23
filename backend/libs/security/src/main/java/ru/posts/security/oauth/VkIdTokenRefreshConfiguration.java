package ru.posts.security.oauth;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestClient;
import ru.posts.persistence.jdbc.OutboxJdbc;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

@AutoConfiguration
@Profile("!openapi")
@EnableConfigurationProperties(VkChannelConnectProperties.class)
@ConditionalOnBean({SocialAccountRepository.class, WorkspaceDataKeyRepository.class, TokenCryptoService.class})
public class VkIdTokenRefreshConfiguration {

    @Bean
    VkTokenMetrics vkTokenMetrics(ObjectProvider<MeterRegistry> meterRegistry) {
        MeterRegistry registry = meterRegistry.getIfAvailable(SimpleMeterRegistry::new);
        return new VkTokenMetrics(registry);
    }

    @Bean
    @ConditionalOnBean(VkAccountIncidentJdbc.class)
    VkAccountGaugeBinder vkAccountGaugeBinder(VkTokenMetrics metrics, VkAccountIncidentJdbc incidents) {
        return new VkAccountGaugeBinder(metrics, incidents);
    }

    @Bean
    VkIdUserTokenRefresher vkIdUserTokenRefresher(
            VkChannelConnectProperties properties,
            SocialAccountRepository accounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            ObjectProvider<PlatformTransactionManager> transactionManager,
            ObjectProvider<VkAccountIncidentJdbc> incidents,
            ObjectProvider<OutboxJdbc> outbox,
            VkTokenMetrics metrics) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(10));
        return new VkIdUserTokenRefresher(
                properties,
                accounts,
                keys,
                crypto,
                RestClient.builder().requestFactory(factory).build(),
                transactionManager.getIfAvailable(),
                incidents.getIfAvailable(),
                outbox.getIfAvailable(),
                metrics);
    }
}
