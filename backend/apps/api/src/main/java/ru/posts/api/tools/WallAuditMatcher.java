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

    static final String WORD_BOUNDARY_BEFORE = "(?<![\\p{L}\\p{N}_])";
    static final String WORD_BOUNDARY_AFTER = "(?![\\p{L}\\p{N}_])";

    private static final Pattern ERID = Pattern.compile("(?i)(?:^|[^a-z0-9])erid(?:\\s*[:=]\\s*|\\s+)([a-z0-9_-]{4,})");
    private static final Pattern PRICE_FROM = Pattern.compile(
            WORD_BOUNDARY_BEFORE + "от\\s+\\d[\\d\\s]*" + "(?:₽|руб(?:лей|ля|\\.)?|р\\.)?" + WORD_BOUNDARY_AFTER,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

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
        boolean hasBareOt = false;
        for (String part : raw.split("[,\\n\\r]+")) {
            String word = part.trim();
            if (word.isEmpty()) {
                continue;
            }
            if (isBareOt(word)) {
                if (!hasBareOt) {
                    words.add(word);
                    hasBareOt = true;
                }
                continue;
            }
            words.add(word);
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
        if (haystack == null) {
            return null;
        }
        boolean priceFromEnabled = false;
        if (triggerWords != null) {
            for (String word : triggerWords) {
                if (word == null || word.isBlank()) {
                    continue;
                }
                if (isBareOt(word)) {
                    priceFromEnabled = true;
                    continue;
                }
                if (containsBounded(haystack, word)) {
                    return word;
                }
            }
        }
        return priceFromEnabled ? firstPriceFrom(haystack) : null;
    }

    static boolean containsBounded(String haystack, String word) {
        Pattern pattern = Pattern.compile(
                WORD_BOUNDARY_BEFORE + Pattern.quote(word) + WORD_BOUNDARY_AFTER,
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
        return pattern.matcher(haystack).find();
    }

    static String firstPriceFrom(String haystack) {
        Matcher matcher = PRICE_FROM.matcher(haystack);
        if (matcher.find()) {
            return matcher.group().trim().replaceAll("\\s+", " ");
        }
        return null;
    }

    static boolean isBareOt(String word) {
        return word != null && "от".equals(word.trim().toLowerCase(Locale.ROOT));
    }

    public static boolean findingStillRelevant(
            String postText, String triggerWord, boolean ad, List<String> triggerWords, boolean searchAds) {
        if (WallAuditMatcher.isBareOt(triggerWord)) {
            return searchAds && ad;
        }
        if (triggerWord != null && triggerWords != null) {
            for (String word : triggerWords) {
                if (word != null && word.equalsIgnoreCase(triggerWord.trim())) {
                    return true;
                }
            }
        }
        String trigger = firstTrigger(postText == null ? "" : postText, triggerWords);
        if (trigger != null) {
            return true;
        }
        return searchAds && ad;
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
