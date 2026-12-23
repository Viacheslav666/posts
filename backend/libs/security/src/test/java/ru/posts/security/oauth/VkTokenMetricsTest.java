package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class VkTokenMetricsTest {

    @Test
    void registersRequiredMetersWithoutHighCardinalityOrSecrets() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        VkTokenMetrics metrics = new VkTokenMetrics(registry);

        metrics.recordRefresh("SDK_COMPATIBLE", "success", Duration.ofMillis(120));
        metrics.recordRefresh("LEGACY", "failure", Duration.ofMillis(40));
        metrics.recordFailure("LEGACY", "invalid_grant");
        metrics.recordScopeLoss("wall");
        metrics.recordScopeLoss("photos");
        metrics.setAccountsMissingScopes(3);
        metrics.setPublicationsWaitingPermissions(7);

        assertThat(registry.find(VkTokenMetrics.REFRESH_TOTAL).counter()).isNotNull();
        assertThat(registry.find(VkTokenMetrics.REFRESH_FAILURES_TOTAL).counter())
                .isNotNull();
        assertThat(registry.find(VkTokenMetrics.SCOPE_LOSS_TOTAL).counter()).isNotNull();
        assertThat(registry.find(VkTokenMetrics.ACCOUNTS_MISSING_SCOPES).gauge())
                .isNotNull();
        assertThat(registry.find(VkTokenMetrics.PUBLICATIONS_WAITING_PERMISSIONS)
                        .gauge())
                .isNotNull();
        assertThat(registry.find(VkTokenMetrics.REFRESH_DURATION).timer()).isNotNull();
        assertThat(metrics.hasOnlyLowCardinalityLabels()).isTrue();

        for (Meter meter : registry.getMeters()) {
            meter.getId().getTags().forEach(tag -> {
                assertThat(tag.getKey()).isNotIn("social_account_id", "user_id", "workspace_id", "account_id");
                assertThat(tag.getValue()).doesNotContain("vk2.");
                assertThat(tag.getValue()).doesNotContain("access_token");
            });
        }
        assertThat(registry.find(VkTokenMetrics.ACCOUNTS_MISSING_SCOPES).gauge().value())
                .isEqualTo(3.0);
        assertThat(registry.find(VkTokenMetrics.PUBLICATIONS_WAITING_PERMISSIONS)
                        .gauge()
                        .value())
                .isEqualTo(7.0);
    }

    @Test
    void unknownStrategyAndIdentityLabelsAreCollapsed() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        VkTokenMetrics metrics = new VkTokenMetrics(registry);

        metrics.recordRefresh("not-a-strategy", "success", Duration.ofMillis(5));
        metrics.recordFailure("019a0000-0002-7000-8000-000000000001", "user_id");
        metrics.recordScopeLoss("vk2.a.secret-token");

        assertThat(registry.find(VkTokenMetrics.REFRESH_TOTAL)
                        .tag("strategy", "unknown")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.find(VkTokenMetrics.REFRESH_FAILURES_TOTAL)
                        .tag("strategy", "unknown")
                        .tag("reason", "http")
                        .counter())
                .isNotNull();
        assertThat(registry.find(VkTokenMetrics.SCOPE_LOSS_TOTAL)
                        .tag("scope", "other")
                        .counter())
                .isNotNull();
        assertThat(metrics.hasOnlyLowCardinalityLabels()).isTrue();
    }
}
