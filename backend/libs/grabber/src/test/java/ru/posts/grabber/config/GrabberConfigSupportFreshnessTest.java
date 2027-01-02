package ru.posts.grabber.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GrabberConfigSupportFreshnessTest {

    @Test
    void defaultsTo24HoursAndParsesRuleOverrides() {
        assertThat(GrabberConfigSupport.freshnessTtl(Map.of())).isEqualTo(Duration.ofHours(24));
        assertThat(GrabberConfigSupport.freshnessTtl(Map.of("schedule", Map.of("freshness_ttl", "PT12H"))))
                .isEqualTo(Duration.ofHours(12));
        assertThat(GrabberConfigSupport.freshnessTtl(Map.of("schedule", Map.of("freshness_hours", 6))))
                .isEqualTo(Duration.ofHours(6));
        assertThat(GrabberConfigSupport.freshnessTtl(Map.of("schedule", Map.of("freshness_ttl", "not-a-duration"))))
                .isEqualTo(Duration.ofHours(24));
    }
}
