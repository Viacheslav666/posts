package ru.posts.cover.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record CoverDocument(boolean gridEnabled, List<CoverWidget> widgets) {

    public CoverDocument {
        widgets = widgets == null ? List.of() : List.copyOf(widgets);
    }

    public static CoverDocument empty() {
        return new CoverDocument(false, List.of());
    }

    @SuppressWarnings("unchecked")
    public static CoverDocument fromMap(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return empty();
        }
        boolean grid = Boolean.TRUE.equals(raw.get("gridEnabled"))
                || "true".equalsIgnoreCase(String.valueOf(raw.getOrDefault("gridEnabled", "false")));
        Object widgetsRaw = raw.get("widgets");
        List<CoverWidget> widgets = new ArrayList<>();
        if (widgetsRaw instanceof List<?> list) {
            int index = 0;
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    widgets.add(widgetFromMap((Map<String, Object>) map, index));
                }
                index++;
            }
        }
        widgets.sort(Comparator.comparingInt(CoverWidget::z));
        return new CoverDocument(grid, widgets);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("gridEnabled", gridEnabled);
        map.put("widgets", widgets.stream().map(CoverWidget::toMap).toList());
        return map;
    }

    @SuppressWarnings("unchecked")
    private static CoverWidget widgetFromMap(Map<String, Object> map, int index) {
        Map<String, Object> props = Map.of();
        Object propsRaw = map.get("props");
        if (propsRaw instanceof Map<?, ?> propsMap) {
            props = (Map<String, Object>) propsMap;
        }
        return new CoverWidget(
                string(map.get("id"), "w" + index),
                string(map.get("type"), "text"),
                intVal(map.get("x"), 40),
                intVal(map.get("y"), 40),
                intVal(map.get("width"), 240),
                intVal(map.get("height"), 80),
                intVal(map.get("z"), index),
                props);
    }

    private static String string(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static int intVal(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
