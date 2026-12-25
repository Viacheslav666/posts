package ru.posts.api.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Trigger-word and advertising (ERID) matching for community wall posts. */
public final class WallAuditMatcher {

    private static final Pattern ERID = Pattern.compile("(?i)(?:^|[^a-z0-9])erid(?:\\s*[:=]\\s*|\\s+)([a-z0-9_-]{4,})");

    private WallAuditMatcher() {}

    public record Match(String triggerWord, boolean ad, String erid) {
        public boolean found() {
            return triggerWord != null || ad;
        }
    }

    public static List<String> parseTriggerWords(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        LinkedHashSet<String> words = new LinkedHashSet<>();
        for (String part : raw.split("[,\\n\\r]+")) {
            String word = part.trim();
            if (!word.isEmpty()) {
                words.add(word);
            }
        }
        return new ArrayList<>(words);
    }

    public static Match match(JsonNode post, List<String> triggerWords, boolean searchAds) {
        String haystack = haystack(post);
        String trigger = firstTrigger(haystack, triggerWords);
        AdMark ad = detectAd(post, haystack);
        boolean keepAd = searchAds && ad.ad();
        if (trigger == null && !keepAd) {
            return new Match(null, ad.ad(), ad.erid());
        }
        return new Match(trigger, ad.ad(), ad.erid());
    }

    static String haystack(JsonNode post) {
        StringBuilder builder = new StringBuilder();
        appendPost(builder, post);
        JsonNode history = post.path("copy_history");
        if (history.isArray()) {
            for (JsonNode item : history) {
                appendPost(builder, item);
            }
        }
        return builder.toString();
    }

    private static void appendPost(StringBuilder builder, JsonNode post) {
        builder.append(' ').append(post.path("text").asText(""));
        builder.append(' ').append(post.path("copyright").path("name").asText(""));
        builder.append(' ').append(post.path("copyright").path("link").asText(""));
        builder.append(' ').append(post.path("ad_marker").asText(""));
        builder.append(' ').append(post.path("ext_id").asText(""));
        appendAttachments(builder, post.path("attachments"));
    }

    private static void appendAttachments(StringBuilder builder, JsonNode attachments) {
        if (!attachments.isArray()) {
            return;
        }
        for (JsonNode attachment : attachments) {
            String type = attachment.path("type").asText("");
            JsonNode payload = type.isBlank() ? attachment : attachment.path(type);
            builder.append(' ').append(payload.path("title").asText(""));
            builder.append(' ').append(payload.path("description").asText(""));
            builder.append(' ').append(payload.path("text").asText(""));
            builder.append(' ').append(payload.path("url").asText(""));
            builder.append(' ').append(payload.path("caption").asText(""));
            builder.append(' ').append(payload.toString());
        }
    }

    static String firstTrigger(String haystack, List<String> triggerWords) {
        if (triggerWords == null || triggerWords.isEmpty() || haystack == null) {
            return null;
        }
        String lower = haystack.toLowerCase(Locale.ROOT);
        for (String word : triggerWords) {
            if (word != null && !word.isBlank() && lower.contains(word.toLowerCase(Locale.ROOT))) {
                return word;
            }
        }
        return null;
    }

    record AdMark(boolean ad, String erid) {}

    static AdMark detectAd(JsonNode post, String haystack) {
        String erid = extractErid(haystack);
        if (erid == null) {
            erid = extractErid(post.toString());
        }
        boolean marked = post.path("marked_as_ads").asInt(0) == 1
                || post.path("marked_as_ads").asBoolean(false)
                || !post.path("ad_marker").asText("").isBlank()
                || post.path("donut").path("is_donut").asBoolean(false)
                || post.path("donut").path("is_donut").asInt(0) == 1
                || containsEridToken(haystack)
                || containsEridToken(post.toString());
        JsonNode history = post.path("copy_history");
        if (history.isArray()) {
            for (JsonNode item : history) {
                AdMark nested = detectAd(item, haystack(item));
                if (nested.ad()) {
                    marked = true;
                }
                if (erid == null) {
                    erid = nested.erid();
                }
            }
        }
        return new AdMark(marked || erid != null, erid);
    }

    static String extractErid(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = ERID.matcher(text);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return null;
    }

    private static boolean containsEridToken(String text) {
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("erid=") || lower.contains("erid:") || lower.contains("erid ");
    }
}
