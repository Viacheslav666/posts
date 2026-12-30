package ru.posts.scheduler.vk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.scheduler.SchedulerApplication;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkIdTokenRefreshConfiguration;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

/**
 * Reproduces the scheduler app wiring: {@link SchedulerApplication} component-scans {@code ru.posts}
 * (auto-configuration classes excluded from the scan, as Spring Boot does), while
 * {@link VkIdUserTokenRefresher} is registered by the {@link VkIdTokenRefreshConfiguration}
 * auto-configuration. Auto-configurations shipped by the scheduler app itself are loaded from its
 * {@code AutoConfiguration.imports}. Every VK scheduler job must be present in that wiring.
 */
class VkSchedulerBeanRegistrationTest {

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(
            basePackages = "ru.posts.scheduler.vk",
            excludeFilters = {
                @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
                @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class),
                @ComponentScan.Filter(type = FilterType.REGEX, pattern = "ru\\.posts\\.scheduler\\.vk\\..*Test.*")
            })
    static class ScannedVkSchedulers {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ScannedVkSchedulers.class)
            .withConfiguration(AutoConfigurations.of(autoConfigurations()))
            .withBean(SocialAccountRepository.class, () -> mock(SocialAccountRepository.class))
            .withBean(WorkspaceDataKeyRepository.class, () -> mock(WorkspaceDataKeyRepository.class))
            .withBean(TokenCryptoService.class, () -> mock(TokenCryptoService.class))
            .withBean(VkAccountIncidentJdbc.class, () -> mock(VkAccountIncidentJdbc.class));

    private static Class<?>[] autoConfigurations() {
        List<Class<?>> classes = new ArrayList<>();
        classes.add(VkIdTokenRefreshConfiguration.class);
        try {
            for (String name : ImportCandidates.load(
                    org.springframework.boot.autoconfigure.AutoConfiguration.class,
                    VkSchedulerBeanRegistrationTest.class.getClassLoader())) {
                if (name.startsWith("ru.posts.scheduler.")) {
                    classes.add(Class.forName(name));
                }
            }
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException(ex);
        }
        return classes.toArray(Class<?>[]::new);
    }

    @Test
    void refresherFromAutoConfigurationIsPresent() {
        runner.run(context -> assertThat(context).hasSingleBean(VkIdUserTokenRefresher.class));
    }

    @Test
    void narrowedRefreshRetrySchedulerIsRegistered() {
        runner.run(context -> assertThat(context).hasSingleBean(VkNarrowedRefreshRetryScheduler.class));
    }

    @Test
    void tokenRefreshSchedulerIsOffByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(VkTokenRefreshScheduler.class));
    }

    @Test
    void tokenRefreshSchedulerIsRegisteredWhenExplicitlyEnabled() {
        runner.withPropertyValues("posts.vk.token-refresh-scheduler.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(VkTokenRefreshScheduler.class));
    }

    @Test
    void narrowedRefreshRetrySchedulerCanBeDisabledExplicitly() {
        runner.withPropertyValues("posts.vk.narrowed-refresh-retry-scheduler.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(VkNarrowedRefreshRetryScheduler.class));
    }

    @Test
    void overdueWaitingPermissionsSchedulerIsRegistered() {
        runner.run(context -> assertThat(context).hasSingleBean(VkOverdueWaitingPermissionsScheduler.class));
    }
}
