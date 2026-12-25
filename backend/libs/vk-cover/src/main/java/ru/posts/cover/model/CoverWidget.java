package ru.posts.cover.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record CoverWidget(
        String id, String type, int x, int y, int width, int height, int z, Map<String, Object> props) {

    public CoverWidget {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        if (type == null) {
            type = "text";
        }
        if (width <= 0) {
            width = 200;
        }
        if (height <= 0) {
            height = 80;
        }
        props = props == null ? Map.of() : Map.copyOf(props);
    }

    public String prop(String key, String fallback) {
        Object value = props.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    public int propInt(String key, int fallback) {
        Object value = props.get(key);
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

    public double propDouble(String key, double fallback) {
        Object value = props.get(key);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public boolean propBool(String key, boolean fallback) {
        Object value = props.get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value == null) {
            return fallback;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("type", type);
        map.put("x", x);
        map.put("y", y);
        map.put("width", width);
        map.put("height", height);
        map.put("z", z);
        map.put("props", props);
        return map;
    }
}
