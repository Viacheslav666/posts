package ru.posts.autopub.content;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public final class AutopubPick {

    private AutopubPick() {}

    public static <T> T unused(List<T> items, Collection<String> used, java.util.function.Function<T, String> keyFn) {
        if (items == null || items.isEmpty()) {
            throw new IllegalStateException("Catalog is empty");
        }
        List<T> fresh = new ArrayList<>();
        for (T item : items) {
            String key = keyFn.apply(item);
            if (used == null || !used.contains(key)) {
                fresh.add(item);
            }
        }
        List<T> pool = fresh.isEmpty() ? items : fresh;
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    public static String str(java.util.Map<String, Object> config, String key, String fallback) {
        if (config == null || config.get(key) == null) {
            return fallback;
        }
        String value = String.valueOf(config.get(key)).trim();
        return value.isEmpty() ? fallback : value;
    }

    public static int integer(java.util.Map<String, Object> config, String key, int fallback) {
        if (config == null || config.get(key) == null) {
            return fallback;
        }
        Object value = config.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public static boolean bool(java.util.Map<String, Object> config, String key, boolean fallback) {
        if (config == null || config.get(key) == null) {
            return fallback;
        }
        Object value = config.get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }
}
