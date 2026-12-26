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
