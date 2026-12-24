package ru.posts.grabber.fetch;

import java.util.Map;
import java.util.regex.Pattern;

/** Human-readable grabber source titles. Numeric VK ids are a last-resort fallback. */
public final class SourceNames {

    private static final Pattern RAW_ID = Pattern.compile("^-?\\d+$");

    private SourceNames() {}

    public static String displayName(String storedName, String sourceId) {
        return displayName(storedName, sourceId, null, null);
    }

    public static String displayName(
            String storedName, String sourceId, Map<String, Object> rawPayload, Map<String, Object> config) {
        if (isHumanReadable(storedName, sourceId)) {
            return storedName.trim();
        }
        String fromRaw = firstHumanReadable(rawPayload, sourceId, "source_name", "group_name", "name");
        if (fromRaw != null) {
            return fromRaw;
        }
        String fromConfig = labelFromConfig(config, sourceId);
        if (fromConfig != null) {
            return fromConfig;
        }
        if (storedName != null && !storedName.isBlank()) {
            return storedName.trim();
        }
        return sourceId == null ? "" : sourceId.trim();
    }

    public static boolean isHumanReadable(String name, String sourceId) {
        if (name == null) {
            return false;
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        if (sourceId != null && trimmed.equals(sourceId.trim())) {
            return false;
        }
        return !RAW_ID.matcher(trimmed).matches();
    }

    private static String firstHumanReadable(Map<String, Object> raw, String sourceId, String... keys) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            Object value = raw.get(key);
            if (value != null && isHumanReadable(value.toString(), sourceId)) {
                return value.toString().trim();
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static String labelFromConfig(Map<String, Object> config, String sourceId) {
        if (config == null || sourceId == null || sourceId.isBlank()) {
            return null;
        }
        Object raw = config.get("source_labels");
        if (!(raw instanceof Map<?, ?> labels)) {
            return null;
        }
        Object direct = labels.get(sourceId);
        if (direct == null && sourceId.startsWith("-")) {
            direct = labels.get(sourceId.substring(1));
        }
        if (direct == null
                && !sourceId.startsWith("-")
                && RAW_ID.matcher(sourceId).matches()) {
            direct = labels.get("-" + sourceId);
        }
        if (direct != null && isHumanReadable(direct.toString(), sourceId)) {
            return direct.toString().trim();
        }
        return null;
    }
}
