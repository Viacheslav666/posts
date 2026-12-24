package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlanLimitsTest {

    @Test
    void alignGrabberRulesCopiesChannelCap() {
        Map<String, Object> aligned =
                PlanLimits.alignGrabberRules(Map.of("channels", 1000, "grabber_rules", 100, "seats", 50));

        assertThat(aligned.get("grabber_rules")).isEqualTo(1000);
        assertThat(aligned.get("channels")).isEqualTo(1000);
        assertThat(aligned.get("seats")).isEqualTo(50);
    }

    @Test
    void alignGrabberRulesKeepsCustomChannelCap() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("channels", 3000);
        source.put("grabber_rules", 100);

        Map<String, Object> aligned = PlanLimits.alignGrabberRules(source);

        assertThat(aligned.get("grabber_rules")).isEqualTo(3000);
    }

    @Test
    void alignGrabberRulesLeavesLimitsWithoutChannels() {
        Map<String, Object> source = Map.of("grabber_rules", 5);

        assertThat(PlanLimits.alignGrabberRules(source)).isSameAs(source);
    }
}
