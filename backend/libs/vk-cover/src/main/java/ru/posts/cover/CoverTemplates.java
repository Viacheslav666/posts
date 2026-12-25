package ru.posts.cover;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.posts.cover.model.CoverDocument;
import ru.posts.cover.model.CoverWidget;

public final class CoverTemplates {

    private CoverTemplates() {}

    public static List<Map<String, Object>> all() {
        return List.of(classic(), stats(), news());
    }

    public static Map<String, Object> classic() {
        CoverDocument doc = new CoverDocument(
                false,
                List.of(
                        widget(
                                "t1",
                                "shape",
                                80,
                                520,
                                700,
                                180,
                                0,
                                Map.of("shape", "rounded", "fill", "#111827", "opacity", 0.7)),
                        widget(
                                "t2",
                                "text",
                                110,
                                545,
                                640,
                                70,
                                1,
                                Map.of("text", "Добро пожаловать", "fontSize", 42, "color", "#FFFFFF")),
                        widget("t3", "datetime", 110, 620, 500, 50, 2, Map.of("fontSize", 24, "color", "#E5E7EB")),
                        widget(
                                "t4",
                                "subscriber",
                                1480,
                                540,
                                380,
                                160,
                                3,
                                Map.of("fontSize", 28, "color", "#FFFFFF"))));
        return template("classic", "Классика", "Фон, приветствие, дата и последний подписчик", doc);
    }

    public static Map<String, Object> stats() {
        CoverDocument doc = new CoverDocument(
                true,
                List.of(
                        widget(
                                "s1",
                                "group_stats",
                                80,
                                80,
                                520,
                                160,
                                0,
                                Map.of("fontSize", 36, "color", "#FFFFFF", "fill", "#0F172A")),
                        widget("s2", "currency", 80, 270, 520, 140, 1, Map.of("fontSize", 28, "color", "#F8FAFC")),
                        widget(
                                "s3",
                                "weather",
                                80,
                                440,
                                420,
                                140,
                                2,
                                Map.of("city", "Москва", "fontSize", 32, "color", "#FFFFFF")),
                        widget("s4", "icon", 1700, 80, 96, 96, 3, Map.of("icon", "star", "color", "#FBBF24"))));
        return template("stats", "Статистика", "Участники, курсы валют и погода", doc);
    }

    public static Map<String, Object> news() {
        CoverDocument doc = new CoverDocument(
                false,
                List.of(
                        widget(
                                "n1",
                                "shape",
                                0,
                                560,
                                1920,
                                208,
                                0,
                                Map.of("shape", "rect", "fill", "#020617", "opacity", 0.75)),
                        widget(
                                "n2",
                                "rss_news",
                                60,
                                590,
                                1200,
                                140,
                                1,
                                Map.of("url", "https://lenta.ru/rss", "fontSize", 32, "color", "#FFFFFF")),
                        widget(
                                "n3",
                                "countdown",
                                1320,
                                590,
                                540,
                                140,
                                2,
                                Map.of(
                                        "targetAt",
                                        "2027-01-01T00:00:00Z",
                                        "label",
                                        "До Нового года",
                                        "fontSize",
                                        32,
                                        "color",
                                        "#FDE68A"))));
        return template("news", "Новости", "Лента RSS и обратный отсчёт", doc);
    }

    private static Map<String, Object> template(String id, String name, String description, CoverDocument document) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("name", name);
        map.put("description", description);
        map.put("document", document.toMap());
        return map;
    }

    private static CoverWidget widget(
            String id, String type, int x, int y, int w, int h, int z, Map<String, Object> props) {
        return new CoverWidget(id, type, x, y, w, h, z, props);
    }
}
