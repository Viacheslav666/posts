package ru.posts.autopub.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.posts.autopub.AutopubProperties;
import ru.posts.autopub.catalog.AutopubCatalog;
import ru.posts.autopub.http.AutopubHttpClient;
import ru.posts.autopub.ssrf.AutopubSsrfException;
import ru.posts.autopub.vk.AutopubVkClient;

class AutopubContentEngineTest {

    private AutopubContentEngine engine;

    @BeforeEach
    void setUp() {
        AutopubProperties properties = new AutopubProperties();
        ObjectMapper mapper = new ObjectMapper();
        engine = new AutopubContentEngine(
                properties, new AutopubHttpClient(properties), new AutopubVkClient(properties, mapper), mapper);
    }

    @Test
    void catalogHasFourteenModules() {
        assertThat(AutopubCatalog.all()).hasSize(14);
    }

    @Test
    void factsSkipRecentlyUsedItems() {
        AutopubDraft first = engine.generate(
                "facts", Map.of(), List.of(), "Europe/Moscow", Instant.parse("2026-12-25T10:00:00Z"), null, null, true);
        AutopubDraft second = engine.generate(
                "facts",
                Map.of(),
                List.of(first.dedupKey()),
                "Europe/Moscow",
                Instant.parse("2026-12-25T10:00:00Z"),
                null,
                null,
                true);
        assertThat(first.text()).isNotBlank();
        assertThat(second.dedupKey()).isNotEqualTo(first.dedupKey());
    }

    @Test
    void holidaysCoverToday() {
        AutopubDraft draft = engine.generate(
                "holidays",
                Map.of(),
                List.of(),
                "Europe/Moscow",
                Instant.parse("2026-12-25T10:00:00Z"),
                null,
                null,
                true);
        assertThat(draft.text()).contains("25.12.2026");
        assertThat(draft.text()).contains("Рождество");
    }

    @Test
    void moviesUseBuiltInCatalogWithoutApiKey() {
        AutopubDraft draft = engine.generate(
                "movies", Map.of("withPoll", true), List.of(), "Europe/Moscow", Instant.now(), null, null, true);
        assertThat(draft.text()).contains("Фильм дня");
        assertThat(draft.poll()).isNotNull();
        assertThat(draft.poll().get("question")).isEqualTo("Смотрели этот фильм?");
    }

    @Test
    void questionsCreatePoll() {
        AutopubDraft draft =
                engine.generate("questions", Map.of(), List.of(), "Europe/Moscow", Instant.now(), null, null, true);
        assertThat(draft.poll()).isNotNull();
        assertThat(draft.text()).isNotBlank();
    }

    @Test
    void rssAndJsonRejectPrivateUrls() {
        assertThatThrownBy(() -> engine.generate(
                        "rss",
                        Map.of("feedUrl", "http://127.0.0.1/feed.xml"),
                        List.of(),
                        "Europe/Moscow",
                        Instant.now(),
                        null,
                        null,
                        false))
                .isInstanceOf(AutopubSsrfException.class);
        assertThatThrownBy(() -> engine.generate(
                        "json",
                        Map.of("url", "http://localhost/post.json"),
                        List.of(),
                        "Europe/Moscow",
                        Instant.now(),
                        null,
                        null,
                        false))
                .isInstanceOf(AutopubSsrfException.class);
    }

    @Test
    void rssParserReadsGuidAndTitle() {
        String xml =
                """
                <rss><channel>
                  <item><title>Hello</title><link>https://example.com/a</link><guid>abc</guid><description>World</description></item>
                </channel></rss>
                """;
        var items = AutopubContentEngine.RssParser.parse(xml);
        assertThat(items).hasSize(1);
        assertThat(items.get(0).key()).isEqualTo("abc");
        assertThat(items.get(0).title()).isEqualTo("Hello");
    }

    @Test
    void weatherPreviewHasCity() {
        AutopubDraft draft = engine.generate(
                "weather",
                Map.of("city", "Казань", "format", "short"),
                List.of(),
                "Europe/Moscow",
                Instant.now(),
                null,
                null,
                true);
        assertThat(draft.text()).contains("Казань");
    }
}
