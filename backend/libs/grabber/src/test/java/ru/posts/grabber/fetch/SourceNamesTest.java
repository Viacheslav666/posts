package ru.posts.grabber.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SourceNamesTest {

    @Test
    void prefersHumanReadableStoredName() {
        assertThat(SourceNames.displayName("Городские новости", "-179558469")).isEqualTo("Городские новости");
    }

    @Test
    void fallsBackToRawPayloadThenConfigThenId() {
        assertThat(SourceNames.displayName("-179558469", "-179558469", Map.of("group_name", "Лента района"), Map.of()))
                .isEqualTo("Лента района");
        assertThat(SourceNames.displayName(
                        "-179558469",
                        "-179558469",
                        Map.of(),
                        Map.of("source_labels", Map.of("-179558469", "Кэш правила"))))
                .isEqualTo("Кэш правила");
        assertThat(SourceNames.displayName("-179558469", "-179558469", Map.of(), Map.of()))
                .isEqualTo("-179558469");
    }

    @Test
    void rawNumericIdIsNotHumanReadable() {
        assertThat(SourceNames.isHumanReadable("-179558469", "-1")).isFalse();
        assertThat(SourceNames.isHumanReadable("179558469", "-179558469")).isFalse();
        assertThat(SourceNames.isHumanReadable("Паблик", "-179558469")).isTrue();
    }
}
