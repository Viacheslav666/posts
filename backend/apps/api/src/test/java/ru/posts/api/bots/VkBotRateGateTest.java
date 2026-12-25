package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class VkBotRateGateTest {

    @Test
    void blocksTokenAfterVkRateLimitCodes() {
        VkBotRateGate gate = new VkBotRateGate(Duration.ZERO);
        assertThat(gate.allow("token-a")).isTrue();
        gate.onVkError("token-a", 6);
        assertThat(gate.allow("token-a")).isFalse();
        assertThat(gate.remaining("token-a")).isPositive();

        VkBotRateGate flood = new VkBotRateGate(Duration.ZERO);
        flood.onVkError("token-b", 9);
        assertThat(flood.allow("token-b")).isFalse();

        VkBotRateGate daily = new VkBotRateGate(Duration.ZERO);
        daily.onVkError("token-c", 29);
        assertThat(daily.allow("token-c")).isFalse();
        assertThat(daily.allow("token-other")).isTrue();
    }
}
