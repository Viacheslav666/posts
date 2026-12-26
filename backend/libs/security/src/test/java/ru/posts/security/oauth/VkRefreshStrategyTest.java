package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class VkRefreshStrategyTest {

    @Test
    void blankDefaultsToLegacy() {
        assertThat(VkRefreshStrategy.parse(null)).isEqualTo(VkRefreshStrategy.LEGACY);
        assertThat(VkRefreshStrategy.parse("  ")).isEqualTo(VkRefreshStrategy.LEGACY);
        assertThat(VkRefreshStrategy.DEFAULT).isEqualTo(VkRefreshStrategy.LEGACY);
    }

    @Test
    void parsesTheThreeNamedStrategies() {
        assertThat(VkRefreshStrategy.parse("legacy")).isEqualTo(VkRefreshStrategy.LEGACY);
        assertThat(VkRefreshStrategy.parse("NO_SCOPE")).isEqualTo(VkRefreshStrategy.NO_SCOPE);
        assertThat(VkRefreshStrategy.parse("sdk-compatible")).isEqualTo(VkRefreshStrategy.SDK_COMPATIBLE);
    }

    @Test
    void productionStrategiesSendPublishingScopes() {
        assertThat(VkRefreshStrategy.LEGACY.sendsScope()).isTrue();
        assertThat(VkRefreshStrategy.SDK_COMPATIBLE.sendsScope()).isTrue();
        assertThat(VkRefreshStrategy.NO_SCOPE.sendsScope()).isFalse();
        assertThat(VkRefreshStrategy.DEFAULT.sendsScope()).isTrue();
    }

    @Test
    void unknownStrategyIsRejected() {
        assertThatThrownBy(() -> VkRefreshStrategy.parse("AUTO"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LEGACY");
    }
}
