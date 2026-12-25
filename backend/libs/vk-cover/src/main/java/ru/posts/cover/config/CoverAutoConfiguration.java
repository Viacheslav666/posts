package ru.posts.cover.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import ru.posts.cover.CoverApplyService;
import ru.posts.cover.CoverTokenResolver;
import ru.posts.cover.render.CoverRenderer;
import ru.posts.cover.resolve.CoverWidgetResolver;
import ru.posts.cover.ssrf.CoverSafeFetcher;
import ru.posts.cover.vk.CoverVkClient;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.VkCoverConfigRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

@AutoConfiguration
@Profile("!openapi")
public class CoverAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    CoverSafeFetcher coverSafeFetcher() {
        return new CoverSafeFetcher();
    }

    @Bean
    @ConditionalOnMissingBean
    CoverVkClient coverVkClient(
            @Value("${posts.social.vk.base-url:${posts.social-inbound.social-base-url:https://api.vk.com}}")
                    String baseUrl,
            @Value("${posts.social.vk.api-version:5.199}") String apiVersion) {
        return new CoverVkClient(baseUrl, apiVersion);
    }

    @Bean
    @ConditionalOnMissingBean
    CoverWidgetResolver coverWidgetResolver(
            CoverSafeFetcher fetcher, CoverVkClient vkClient, ObjectProvider<ObjectMapper> objectMapper) {
        return new CoverWidgetResolver(fetcher, vkClient, objectMapper.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    @ConditionalOnMissingBean
    CoverRenderer coverRenderer(CoverWidgetResolver resolver, CoverSafeFetcher fetcher) {
        return new CoverRenderer(resolver, fetcher);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({TokenCryptoService.class, SocialAccountRepository.class, WorkspaceDataKeyRepository.class})
    CoverTokenResolver coverTokenResolver(
            SocialAccountRepository socialAccountRepository,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto) {
        return new CoverTokenResolver(socialAccountRepository, keys, crypto);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({VkCoverConfigRepository.class, ChannelRepository.class, CoverRenderer.class, CoverVkClient.class
    })
    CoverApplyService coverApplyService(
            VkCoverConfigRepository covers,
            ChannelRepository channels,
            CoverRenderer renderer,
            CoverVkClient vkClient,
            ObjectProvider<CoverTokenResolver> tokens) {
        return new CoverApplyService(covers, channels, renderer, vkClient, tokens.getIfAvailable());
    }
}
