package ru.posts.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import ru.posts.ratelimit.config.VkRateLimitCooldownProperties;

class VkRateLimitCooldownTest {

    @Test
    void error29PausesOneHourThenEscalatesToFour() {
        VkRateLimitCooldownProperties props = new VkRateLimitCooldownProperties();
        assertThat(VkRateLimitCooldown.pauseFor(29, 1, props)).isEqualTo(Duration.ofHours(1));
        assertThat(VkRateLimitCooldown.pauseFor(29, 2, props)).isEqualTo(Duration.ofHours(2));
        assertThat(VkRateLimitCooldown.pauseFor(29, 3, props)).isEqualTo(Duration.ofHours(4));
        assertThat(VkRateLimitCooldown.pauseFor(29, 4, props)).isEqualTo(Duration.ofHours(4));
        assertThat(VkRateLimitCooldown.shouldStopRetrying(29)).isTrue();
    }

    @Test
    void error9PausesFifteenMinutes() {
        assertThat(VkRateLimitCooldown.pauseFor(9, 1, null)).isEqualTo(Duration.ofMinutes(15));
        assertThat(VkRateLimitCooldown.shouldStopRetrying(9)).isTrue();
    }

    @Test
    void error6KeepsShortBackoffUntilRepeated() {
        VkRateLimitCooldownProperties props = new VkRateLimitCooldownProperties();
        assertThat(VkRateLimitCooldown.pauseFor(6, 1, props)).isEqualTo(Duration.ZERO);
        assertThat(VkRateLimitCooldown.shouldStopRetrying(6)).isFalse();
        assertThat(VkRateLimitCooldown.shouldPauseRule(6, 1, props)).isFalse();
        assertThat(VkRateLimitCooldown.pauseFor(6, 8, props)).isEqualTo(Duration.ofMinutes(2));
    }

    @Test
    void russianReasonIncludesCodeLabelAndStamp() {
        Instant until = Instant.parse("2026-12-25T15:10:00Z");
        String reason = VkRateLimitCooldown.russianReason(29, until, ZoneId.of("Europe/Moscow"));
        assertThat(reason).isEqualTo("Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 2026-12-25 18:10");
        assertThat(reason).doesNotContain("—");
    }

    @Test
    void tokenKeyDoesNotContainTheToken() {
        String key = VkRateLimitCooldown.tokenKey("super-secret-token");
        assertThat(key).startsWith("vk-token:");
        assertThat(key).doesNotContain("super-secret-token");
    }

    @Test
    void penaltyStoreKeepsTheTokenCooldownWithoutTheRawSecret() {
        InMemoryRateLimitPenaltyStore store = new InMemoryRateLimitPenaltyStore();
        VkRateLimitCooldown.applyTokenCooldown(null, store, "super-secret-token", "grabber:abcd", Duration.ofHours(1));
        assertThat(VkRateLimitCooldown.tokenCoolingDown(null, store, "super-secret-token"))
                .isTrue();
        assertThat(store.get(VkRateLimitCooldown.penaltyStoreKey(VkRateLimitCooldown.tokenKey("super-secret-token"))))
                .isAfter(Instant.now());
        VkRateLimitCooldown.clearTokenCooldown(null, store, "super-secret-token", "grabber:abcd");
        assertThat(VkRateLimitCooldown.tokenCoolingDown(null, store, "super-secret-token"))
                .isFalse();
    }
}
