package ru.posts.autopub.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Profile;
import ru.posts.autopub.AutopubProperties;
import ru.posts.autopub.content.AutopubContentEngine;
import ru.posts.autopub.http.AutopubHttpClient;
import ru.posts.autopub.run.AutopubTokenResolver;
import ru.posts.autopub.vk.AutopubVkClient;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

@AutoConfiguration
@Profile("!openapi")
@EnableConfigurationProperties(AutopubProperties.class)
@ComponentScan(basePackages = "ru.posts.autopub")
public class AutopubAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    AutopubHttpClient autopubHttpClient(AutopubProperties properties) {
        return new AutopubHttpClient(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    AutopubVkClient autopubVkClient(AutopubProperties properties, ObjectMapper mapper) {
        return new AutopubVkClient(properties, mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    AutopubContentEngine autopubContentEngine(
            AutopubProperties properties, AutopubHttpClient http, AutopubVkClient vk, ObjectMapper mapper) {
        return new AutopubContentEngine(properties, http, vk, mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({TokenCryptoService.class, WorkspaceDataKeyRepository.class})
    AutopubTokenResolver autopubTokenResolver(TokenCryptoService crypto, WorkspaceDataKeyRepository keys) {
        return new AutopubTokenResolver(crypto, keys);
    }
}
