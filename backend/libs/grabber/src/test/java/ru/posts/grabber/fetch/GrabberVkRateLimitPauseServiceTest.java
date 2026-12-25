package ru.posts.grabber.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.ratelimit.InMemoryRateLimitPenaltyStore;
import ru.posts.ratelimit.config.VkRateLimitCooldownProperties;

class GrabberVkRateLimitPauseServiceTest {

    @Test
    void consecutiveRateLimitHitsEscalateThePause() {
        GrabberVkRateLimitPauseService service =
                new GrabberVkRateLimitPauseService(new VkRateLimitCooldownProperties(), null);
        AutomationRuleEntity rule = new AutomationRuleEntity();
        Instant now = Instant.parse("2026-12-25T12:00:00Z");

        assertThat(service.applyIfNeeded(rule, "token", 29, now)).isTrue();
        Instant first = rule.getRateLimitPausedUntil();
        assertThat(first).isEqualTo(now.plusSeconds(3600));
        assertThat(rule.getRateLimitPauseReason())
                .isEqualTo("Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 2026-12-25 16:00");

        Instant later = now.plusSeconds(3600);
        assertThat(service.applyIfNeeded(rule, "token", 29, later)).isTrue();
        assertThat(rule.getRateLimitPausedUntil()).isEqualTo(later.plusSeconds(7200));
    }

    @Test
    void expiredPauseClearsAutomatically() {
        GrabberVkRateLimitPauseService service = new GrabberVkRateLimitPauseService();
        AutomationRuleEntity rule = new AutomationRuleEntity();
        Instant now = Instant.parse("2026-12-25T12:00:00Z");
        rule.setRateLimitPausedUntil(now.minusSeconds(1));
        rule.setRateLimitPauseReason("old");

        assertThat(service.clearIfExpired(rule, now)).isTrue();
        assertThat(rule.getRateLimitPausedUntil()).isNull();
        assertThat(service.isPaused(rule, now)).isFalse();
    }

    @Test
    void manualResumeClearsTheSharedTokenCooldown() {
        InMemoryRateLimitPenaltyStore store = new InMemoryRateLimitPenaltyStore();
        GrabberVkRateLimitPauseService service =
                new GrabberVkRateLimitPauseService(new VkRateLimitCooldownProperties(), null, store);
        AutomationRuleEntity rule = new AutomationRuleEntity();
        Instant now = Instant.parse("2026-12-25T12:00:00Z");
        assertThat(service.applyIfNeeded(rule, "token", 9, now)).isTrue();
        assertThat(rule.getRateLimitPauseReason()).contains("VK API #9");
        assertThat(rule.getRateLimitPauseReason()).contains("Flood control");

        service.clearManual(rule, "token", now.plusSeconds(10));
        assertThat(rule.getRateLimitPausedUntil()).isNull();
        assertThat(service.syncFromTokenCooldown(rule, "token", now.plusSeconds(10)))
                .isFalse();
    }
}
