package ru.posts.cover.render;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.posts.cover.CoverCanvas;
import ru.posts.cover.model.CoverDocument;
import ru.posts.cover.model.CoverWidget;
import ru.posts.cover.resolve.CoverWidgetResolver;
import ru.posts.cover.ssrf.CoverSafeFetcher;

class CoverRendererTest {

    @Test
    void rendersValid1920x768Png() throws Exception {
        CoverSafeFetcher fetcher = new CoverSafeFetcher();
        CoverWidgetResolver resolver = new CoverWidgetResolver(fetcher, null, new ObjectMapper());
        CoverRenderer renderer = new CoverRenderer(resolver, fetcher);
        CoverDocument document = new CoverDocument(
                false,
                List.of(
                        new CoverWidget(
                                "1", "shape", 40, 40, 400, 200, 0, Map.of("shape", "rounded", "fill", "#2563EB")),
                        new CoverWidget("2", "text", 60, 80, 360, 80, 1, Map.of("text", "Обложка", "fontSize", 40)),
                        new CoverWidget("3", "icon", 500, 40, 80, 80, 2, Map.of("icon", "star", "color", "#FBBF24")),
                        new CoverWidget(
                                "4",
                                "countdown",
                                60,
                                300,
                                400,
                                80,
                                3,
                                Map.of("targetAt", "2027-01-01T00:00:00Z", "fontSize", 28)),
                        new CoverWidget("5", "datetime", 60, 400, 400, 60, 4, Map.of("fontSize", 24))));
        byte[] png = renderer.renderPng(
                null, document, new CoverWidgetResolver.ResolveContext(null, null, "Europe/Moscow", null));
        assertThat(png).isNotEmpty();
        assertThat(png[0]).isEqualTo((byte) 0x89);
        assertThat(png[1]).isEqualTo((byte) 0x50);
        BufferedImage image = CoverRenderer.readPng(png);
        assertThat(image.getWidth()).isEqualTo(CoverCanvas.WIDTH);
        assertThat(image.getHeight()).isEqualTo(CoverCanvas.HEIGHT);
    }
}
