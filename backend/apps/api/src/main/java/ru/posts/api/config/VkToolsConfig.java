package ru.posts.api.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import ru.posts.api.tools.VkToolsProperties;

@Configuration
@EnableConfigurationProperties(VkToolsProperties.class)
public class VkToolsConfig {

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "posts.tools.vk.worker-enabled", havingValue = "true", matchIfMissing = true)
    static class Scheduling {}
}
