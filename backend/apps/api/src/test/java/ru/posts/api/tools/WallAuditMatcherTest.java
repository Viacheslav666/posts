package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class WallAuditMatcherTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void parsesTriggerWordsFromLinesAndCommas() {
        assertThat(WallAuditMatcher.parseTriggerWords("Казино, ставки\nзайм"))
                .containsExactly("Казино", "ставки", "займ");
    }

    @Test
    void keepsBareOtInTriggerList() {
        assertThat(WallAuditMatcher.parseTriggerWords("казино, от\nОт, займ")).containsExactly("казино", "от", "займ");
    }

    @Test
    void findsTriggerWordsCaseInsensitiveInTextAndLinks() throws Exception {
        ObjectNode post = mapper.createObjectNode();
        post.put("text", "Новый ЗАЙМ без справок");
        post.putArray("attachments")
                .addObject()
                .put("type", "link")
                .putObject("link")
                .put("url", "https://example.test/?q=1")
                .put("title", "подробнее");
        WallAuditMatcher.Match match = WallAuditMatcher.match(post, List.of("займ"), false);
        assertThat(match.found()).isTrue();
        assertThat(match.triggerWord()).isEqualTo("займ");
        assertThat(match.ad()).isFalse();
    }

    @Test
    void doesNotMatchTriggerInsideAnotherWord() {
        ObjectNode post = mapper.createObjectNode();
        post.put("text", "Нужна отработка смены и займовый калькулятор");
        assertThat(WallAuditMatcher.match(post, List.of("от", "займ"), false).found())
                .isFalse();
        assertThat(WallAuditMatcher.containsBounded("отработка", "от")).isFalse();
        assertThat(WallAuditMatcher.containsBounded("цена от 5000", "от")).isTrue();
    }

    @Test
    void matchesPriceFromPattern() {
        ObjectNode spaced = mapper.createObjectNode();
        spaced.put("text", "Курс от 5000");
        assertThat(WallAuditMatcher.match(spaced, List.of("казино", "от"), false)
                        .triggerWord())
                .isEqualTo("от 5000");

        ObjectNode ruble = mapper.createObjectNode();
        ruble.put("text", "Билеты от 500 ₽ сегодня");
        assertThat(WallAuditMatcher.match(ruble, List.of("от"), false).found()).isTrue();

        ObjectNode rub = mapper.createObjectNode();
        rub.put("text", "Стоимость от 1000 руб");
        assertThat(WallAuditMatcher.match(rub, List.of("займ", "от"), false).triggerWord())
                .contains("от 1000");
    }

    @Test
    void matchesPriceFromOnlyWhenOtIsAnExplicitTrigger() {
        ObjectNode post = mapper.createObjectNode();
        post.put("text", "Участок от 25 до 200 метров");
        WallAuditMatcher.Match withoutOt = WallAuditMatcher.match(post, List.of("ERID", "ЕРИД"), false);
        assertThat(withoutOt.found()).isFalse();
        assertThat(withoutOt.triggerWord()).isNull();

        WallAuditMatcher.Match withOt = WallAuditMatcher.match(post, List.of("ERID", "ЕРИД", "от"), false);
        assertThat(withOt.found()).isTrue();
        assertThat(withOt.triggerWord()).isEqualTo("от 25");
    }

    @Test
    void detectsEridInTextAndMarksAdvertising() {
        ObjectNode post = mapper.createObjectNode();
        post.put("text", "Партнёрский материал erid: 2VtzqwAbCd");
        WallAuditMatcher.Match skipped = WallAuditMatcher.match(post, List.of("казино"), false);
        assertThat(skipped.triggerWord()).isNull();
        assertThat(skipped.ad()).isTrue();
        WallAuditMatcher.Match found = WallAuditMatcher.match(post, List.of("казино"), true);
        assertThat(found.found()).isTrue();
        assertThat(found.ad()).isTrue();
        assertThat(found.erid()).isEqualTo("2VtzqwAbCd");
    }

    @Test
    void dropsFindingsThatNoLongerMatchUpdatedTriggers() {
        assertThat(WallAuditMatcher.findingStillRelevant("Кредит наличными", "кредит", false, List.of("займ"), false))
                .isFalse();
        assertThat(WallAuditMatcher.findingStillRelevant("от партнёра", "от", false, List.of("займ"), false))
                .isFalse();
        assertThat(WallAuditMatcher.findingStillRelevant("Быстрый займ", "займ", false, List.of("займ"), false))
                .isTrue();
        assertThat(WallAuditMatcher.findingStillRelevant("Курс от 5000", "от 5000", false, List.of("займ"), false))
                .isFalse();
        assertThat(WallAuditMatcher.findingStillRelevant(
                        "Курс от 5000", "от 5000", false, List.of("займ", "от"), false))
                .isTrue();
        assertThat(WallAuditMatcher.findingStillRelevant("Реклама erid: abcd", null, true, List.of("займ"), true))
                .isTrue();
        assertThat(WallAuditMatcher.findingStillRelevant("Реклама erid: abcd", null, true, List.of("займ"), false))
                .isFalse();
    }

    @Test
    void detectsMarkedAsAdsAndAdMarker() {
        ObjectNode marked = mapper.createObjectNode();
        marked.put("text", "Обычный текст");
        marked.put("marked_as_ads", 1);
        assertThat(WallAuditMatcher.match(marked, List.of(), true).ad()).isTrue();

        ObjectNode marker = mapper.createObjectNode();
        marker.put("text", "Обычный текст");
        marker.put("ad_marker", "token");
        assertThat(WallAuditMatcher.match(marker, List.of(), true).found()).isTrue();
    }
}
