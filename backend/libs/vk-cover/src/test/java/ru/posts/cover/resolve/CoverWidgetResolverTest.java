package ru.posts.cover.resolve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.posts.cover.model.CoverWidget;
import ru.posts.cover.model.ResolvedWidget;
import ru.posts.cover.ssrf.CoverSafeFetcher;
import ru.posts.cover.ssrf.CoverSsrfBlockedException;

class CoverWidgetResolverTest {

    private final CoverWidgetResolver resolver =
            new CoverWidgetResolver(new CoverSafeFetcher(), null, new ObjectMapper());

    @Test
    void resolvesDatetimeAndCountdownWithoutNetwork() {
        CoverWidget datetime = new CoverWidget("d", "datetime", 0, 0, 100, 40, 0, Map.of());
        ResolvedWidget resolved = resolver.resolve(
                datetime,
                new CoverWidgetResolver.ResolveContext(null, null, "UTC", Instant.parse("2026-12-25T10:15:00Z")));
        assertThat(resolved.text()).contains("25.12.2026");

        CoverWidget countdown =
                new CoverWidget("c", "countdown", 0, 0, 100, 40, 0, Map.of("targetAt", "2026-12-26T12:15:00Z"));
        ResolvedWidget left = resolver.resolve(
                countdown,
                new CoverWidgetResolver.ResolveContext(null, null, "UTC", Instant.parse("2026-12-25T10:15:00Z")));
        assertThat(left.text()).contains("1д");
    }

    @Test
    void jsonAndRssRejectPrivateUrls() {
        CoverWidget json =
                new CoverWidget("j", "json_text", 0, 0, 100, 40, 0, Map.of("url", "http://127.0.0.1/data.json"));
        assertThatThrownBy(() -> resolver.resolve(json, null)).isInstanceOf(CoverSsrfBlockedException.class);

        CoverWidget rss = new CoverWidget("r", "rss_news", 0, 0, 100, 40, 0, Map.of("url", "http://192.168.0.10/rss"));
        assertThatThrownBy(() -> resolver.resolve(rss, null)).isInstanceOf(CoverSsrfBlockedException.class);
    }

    @Test
    void parsesRssTitle() throws Exception {
        String xml =
                """
                <?xml version="1.0"?>
                <rss><channel><item><title>Первая новость</title></item></channel></rss>
                """;
        assertThat(CoverWidgetResolver.firstRssTitle(xml)).isEqualTo("Первая новость");
    }
}
