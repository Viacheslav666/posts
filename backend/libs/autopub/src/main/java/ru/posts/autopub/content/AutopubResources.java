package ru.posts.autopub.content;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

public final class AutopubResources {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AutopubResources() {}

    public static List<String> strings(String name) {
        return read(name, new TypeReference<List<String>>() {});
    }

    public static List<Map<String, Object>> maps(String name) {
        return read(name, new TypeReference<List<Map<String, Object>>>() {});
    }

    public static Map<String, Object> map(String name) {
        return read(name, new TypeReference<Map<String, Object>>() {});
    }

    public static JsonNode tree(String name) {
        try (InputStream in = open(name)) {
            return MAPPER.readTree(in);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read " + name, ex);
        }
    }

    private static <T> T read(String name, TypeReference<T> type) {
        try (InputStream in = open(name)) {
            return MAPPER.readValue(in, type);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read " + name, ex);
        }
    }

    private static InputStream open(String name) {
        InputStream in = AutopubResources.class.getResourceAsStream("/autopub/" + name);
        if (in == null) {
            throw new IllegalStateException("Missing resource autopub/" + name);
        }
        return in;
    }
}
