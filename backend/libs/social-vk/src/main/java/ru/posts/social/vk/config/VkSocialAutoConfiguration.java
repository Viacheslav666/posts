package ru.posts.social.vk.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import ru.posts.social.api.ApiCallThrottle;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.api.SocialModerationPort;
import ru.posts.social.vk.VkAdapterProperties;
import ru.posts.social.vk.VkSocialAdapter;
import ru.posts.social.vk.VkSocialModerationAdapter;

@AutoConfiguration
@ConditionalOnProperty(name = "posts.publisher.network", havingValue = "vk")
@EnableConfigurationProperties(VkAdapterProperties.class)
public class VkSocialAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(SocialAdapter.class)
    SocialAdapter vkSocialAdapter(
            VkAdapterProperties properties, ObjectMapper objectMapper, ObjectProvider<ApiCallThrottle> throttle) {
        return new VkSocialAdapter(properties, objectMapper, throttle.getIfAvailable(() -> ApiCallThrottle.NONE));
    }

    @Bean
    @ConditionalOnMissingBean(SocialModerationPort.class)
    SocialModerationPort vkSocialModerationPort(
            VkAdapterProperties properties, ObjectMapper objectMapper, ObjectProvider<ApiCallThrottle> throttle) {
        return new VkSocialModerationAdapter(
                properties, objectMapper, throttle.getIfAvailable(() -> ApiCallThrottle.NONE));
    }
}
