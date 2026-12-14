package ru.posts.api.post;

import java.util.Map;

/** Reads publication.meta fields written by the VK publisher. */
public final class PublicationMeta {

    private PublicationMeta() {}

    public static String recommendation(Map<String, Object> meta) {
        return text(meta, "recommendation");
    }

    public static String providerMethod(Map<String, Object> meta) {
        return text(meta, "vk_method");
    }

    private static String text(Map<String, Object> meta, String key) {
        if (meta == null || meta.get(key) == null) {
            return null;
        }
        String value = meta.get(key).toString();
        return value.isBlank() ? null : value;
    }
}
