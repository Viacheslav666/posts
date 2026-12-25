package ru.posts.contests;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContestCatalogTest {

    @Test
    void catalogHasTenMechanicsAndThemedPresets() {
        Map<String, Object> snapshot = ContestCatalog.snapshot();
        assertThat(snapshot.get("subtitle").toString()).doesNotContain("\u2014");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mechanics = (List<Map<String, Object>>) snapshot.get("mechanics");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> current = (List<Map<String, Object>>) snapshot.get("current");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> themes = (List<Map<String, Object>>) snapshot.get("themes");
        assertThat(mechanics).hasSize(10);
        assertThat(current).hasSize(3);
        assertThat(themes).hasSize(6);
        assertThat(ContestCatalog.defaultConfig(ContestTypes.SAFE, "dice")).containsKey("code");
        assertThat(ContestCatalog.defaultPrizes("gift_hunt").get(0).get("remaining"))
                .isEqualTo(3);
    }
}
