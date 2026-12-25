package ru.posts.api.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import ru.posts.api.admin.PlatformAdminProperties;

@Configuration
@EnableConfigurationProperties(PlatformAdminProperties.class)
public class PlatformAdminConfig {}
