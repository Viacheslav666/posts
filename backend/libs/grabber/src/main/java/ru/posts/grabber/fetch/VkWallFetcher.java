package ru.posts.grabber.fetch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import ru.posts.grabber.media.GrabbedAttachments;
import ru.posts.ratelimit.SocialRateLimiter;
import ru.posts.ratelimit.VkRateLimitCooldown;
import ru.posts.ratelimit.config.VkRateLimitCooldownProperties;

/** Reads VK wall posts for grabber sources (wall.get). */
@Component
@Profile("!openapi")
public class VkWallFetcher {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiVersion;
    private final int retryAttempts;
    private final long retryBackoffMs;
    private final SocialRateLimiter rateLimiter;
    private final VkRateLimitCooldownProperties cooldownProperties;

    public VkWallFetcher(
            ObjectMapper objectMapper, String baseUrl, String apiVersion, int retryAttempts, long retryBackoffMs) {
        this(objectMapper, baseUrl, apiVersion, retryAttempts, retryBackoffMs, (SocialRateLimiter) null);
    }

    @Autowired
    public VkWallFetcher(
            ObjectMapper objectMapper,
            @Value("${posts.grabber.vk.base-url:https://api.vk.com}") String baseUrl,
            @Value("${posts.grabber.vk.api-version:5.199}") String apiVersion,
            @Value("${posts.grabber.vk.retry-attempts:3}") int retryAttempts,
            @Value("${posts.grabber.vk.retry-backoff-ms:500}") long retryBackoffMs,
            ObjectProvider<SocialRateLimiter> rateLimiter,
            ObjectProvider<VkRateLimitCooldownProperties> cooldownProperties) {
        this(
                objectMapper,
                baseUrl,
                apiVersion,
                retryAttempts,
                retryBackoffMs,
                rateLimiter == null ? null : rateLimiter.getIfAvailable(),
                cooldownProperties == null ? null : cooldownProperties.getIfAvailable());
    }

    public VkWallFetcher(
            ObjectMapper objectMapper,
            String baseUrl,
            String apiVersion,
            int retryAttempts,
            long retryBackoffMs,
            SocialRateLimiter rateLimiter) {
        this(objectMapper, baseUrl, apiVersion, retryAttempts, retryBackoffMs, rateLimiter, null);
    }

    public VkWallFetcher(
            ObjectMapper objectMapper,
            String baseUrl,
            String apiVersion,
            int retryAttempts,
            long retryBackoffMs,
            SocialRateLimiter rateLimiter,
            VkRateLimitCooldownProperties cooldownProperties) {
        this.objectMapper = objectMapper;
        this.apiVersion = apiVersion;
        this.retryAttempts = Math.max(1, retryAttempts);
        this.retryBackoffMs = Math.max(0, retryBackoffMs);
        this.rateLimiter = rateLimiter;
        this.cooldownProperties = cooldownProperties == null ? new VkRateLimitCooldownProperties() : cooldownProperties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(15));
        String normalized = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.restClient =
                RestClient.builder().baseUrl(normalized).requestFactory(factory).build();
    }

    /**
     * Numeric ids are community owner ids (a bare positive id is negated). Screen names and
     * {@code vk.com/team} go out as {@code domain} with no {@code owner_id}.
     */
    public static WallLookup lookup(String sourceId) {
        String value = sourceId == null ? "" : sourceId.trim();
        if (value.matches("-?\\d+")) {
            if (!value.startsWith("-")) {
                value = "-" + value;
            }
            return new WallLookup("owner_id", value);
        }
        return new WallLookup("domain", value);
    }

    public record WallLookup(String param, String value) {}

    /**
     * One wall.get page. A missing or non-array {@code response.items} is malformed, never an empty
     * wall. {@code items: []} is an empty wall.
     */
    public record WallPage(
            List<SourceCandidate> items,
            Integer errorCode,
            String errorMsg,
            Integer httpStatus,
            boolean network,
            boolean malformed) {

        public static WallPage ok(List<SourceCandidate> items) {
            return new WallPage(items == null ? List.of() : List.copyOf(items), null, null, null, false, false);
        }

        public static WallPage error(int code, String message) {
            return new WallPage(List.of(), code, message, null, false, false);
        }

        public static WallPage http(int status, String message) {
            return new WallPage(List.of(), null, message, status, false, false);
        }

        public static WallPage network(String message) {
            return new WallPage(List.of(), null, message, null, true, false);
        }

        public static WallPage malformed(String message) {
            return new WallPage(List.of(), null, message, null, false, true);
        }

        public boolean ok() {
            return !malformed && errorCode == null && !network && (httpStatus == null || httpStatus < 400);
        }

        /** Rate limit 6/9/29, VK internal 10, HTTP 5xx, and network failures. */
        public boolean transientFailure() {
            if (malformed) {
                return false;
            }
            if (network) {
                return true;
            }
            if (httpStatus != null && httpStatus >= 500) {
                return true;
            }
            return errorCode != null && (errorCode == 6 || errorCode == 9 || errorCode == 10 || errorCode == 29);
        }

        public String describe() {
            if (malformed) {
                return "VK wall.get malformed: " + (errorMsg == null ? "" : errorMsg);
            }
            if (errorCode != null) {
                return "VK wall.get failed: code=" + errorCode + " " + (errorMsg == null ? "" : errorMsg);
            }
            if (httpStatus != null) {
                return "VK wall.get HTTP " + httpStatus;
            }
            if (network) {
                return "VK wall.get network: " + (errorMsg == null ? "" : errorMsg);
            }
            return "VK wall.get failed";
        }
    }

    public List<SourceCandidate> fetch(String sourceId, String accessToken, int count) {
        WallPage page = fetchPageWithRetry(sourceId, accessToken, count, 0);
        if (!page.ok()) {
            throw new IllegalStateException(page.describe());
        }
        return page.items();
    }

    public WallPage fetchPageWithRetry(String sourceId, String accessToken, int count, int offset) {
        if (VkRateLimitCooldown.tokenCoolingDown(rateLimiter, accessToken)) {
            return WallPage.error(29, "VK token cooldown");
        }
        WallPage last = WallPage.network("no attempt");
        int attempts = retryAttempts;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            last = fetchPage(sourceId, accessToken, count, offset);
            if (VkRateLimitCooldown.shouldStopRetrying(last.errorCode())) {
                return last;
            }
            if (!last.transientFailure() || attempt == attempts) {
                return last;
            }
            GrabberVkRateLimit.sleepBackoff(retryBackoffMs, attempt);
        }
        return last;
    }

    public WallPage fetchPage(String sourceId, String accessToken, int count, int offset) {
        if (!GrabberVkRateLimit.acquire(rateLimiter, accessToken)) {
            return WallPage.error(6, "VK rate limiter denied a slot");
        }
        WallLookup lookup = lookup(sourceId);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add(lookup.param(), lookup.value());
        form.add("count", String.valueOf(Math.max(1, Math.min(count, 100))));
        form.add("offset", String.valueOf(Math.max(0, offset)));
        form.add("filter", "owner");
        form.add("extended", "1");
        form.add("access_token", accessToken);
        form.add("v", apiVersion);
        JsonNode body;
        try {
            body = restClient
                    .post()
                    .uri("/method/wall.get")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            return WallPage.http(ex.getStatusCode().value(), redact(ex.getResponseBodyAsString(), accessToken));
        } catch (ResourceAccessException ex) {
            return WallPage.network(redact(ex.getMessage(), accessToken));
        } catch (RuntimeException ex) {
            return WallPage.malformed(redact(ex.getMessage(), accessToken));
        }
        return parseWall(sourceId, body, accessToken);
    }

    /**
     * Resolves a screen name to a community owner id ({@code -groupId}). Personal pages and unknown
     * names are rejected.
     */
    public String resolveCommunityOwnerId(String screenName, String accessToken) {
        if (VkRateLimitCooldown.tokenCoolingDown(rateLimiter, accessToken)
                || !GrabberVkRateLimit.acquire(rateLimiter, accessToken)) {
            throw new IllegalArgumentException("Не удалось проверить источник VK");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("screen_name", screenName == null ? "" : screenName.trim());
        form.add("access_token", accessToken);
        form.add("v", apiVersion);
        JsonNode body;
        try {
            body = restClient
                    .post()
                    .uri("/method/utils.resolveScreenName")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            throw new IllegalArgumentException("Не удалось проверить источник VK");
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Не удалось проверить источник VK");
        }
        if (body == null
                || body.has("error")
                || !body.has("response")
                || body.get("response").isNull()) {
            throw new IllegalArgumentException("Не удалось найти сообщество VK");
        }
        JsonNode response = body.get("response");
        if (!response.isObject()) {
            throw new IllegalArgumentException("Не удалось найти сообщество VK");
        }
        String type = response.path("type").asText("");
        long objectId = response.path("object_id").asLong(0);
        if (objectId == 0) {
            throw new IllegalArgumentException("Не удалось найти сообщество VK");
        }
        if ("user".equalsIgnoreCase(type)) {
            throw new IllegalArgumentException("Источник должен быть сообществом. Личные страницы не поддерживаются.");
        }
        if (!"group".equalsIgnoreCase(type) && !"page".equalsIgnoreCase(type) && !"event".equalsIgnoreCase(type)) {
            throw new IllegalArgumentException("Источник должен быть сообществом. Личные страницы не поддерживаются.");
        }
        return "-" + objectId;
    }

    private WallPage parseWall(String sourceId, JsonNode body, String accessToken) {
        if (body == null || body.isNull()) {
            return WallPage.malformed("empty response");
        }
        if (body.has("error")) {
            int code = body.path("error").path("error_code").asInt(0);
            String msg = redact(body.path("error").path("error_msg").asText(""), accessToken);
            if (VkRateLimitCooldown.isHardCooldown(code)) {
                Duration pause = VkRateLimitCooldown.pauseFor(code, 1, cooldownProperties);
                VkRateLimitCooldown.applyTokenCooldown(
                        rateLimiter, accessToken, GrabberVkRateLimit.accountKey(accessToken), pause);
            }
            return WallPage.error(code, msg);
        }
        JsonNode response = body.get("response");
        if (response == null || !response.isObject()) {
            return WallPage.malformed("response is not an object");
        }
        JsonNode items = response.get("items");
        if (items == null || !items.isArray()) {
            return WallPage.malformed("items is not an array");
        }
        Map<Long, String> profileNames = profileNames(response.path("profiles"));
        Map<Long, String> groupNames = groupNames(response.path("groups"));
        List<SourceCandidate> out = new ArrayList<>();
        for (JsonNode item : items) {
            out.add(mapItem(sourceId, item, profileNames, groupNames));
        }
        return WallPage.ok(out);
    }

    public static String redact(String message, String secret) {
        String value = GrabberSourceScan.redact(message, secret);
        return value.replaceAll("(?i)access_token=[^&\\s]+", "access_token=[redacted]");
    }

    private static Map<Long, String> groupNames(JsonNode groups) {
        Map<Long, String> names = new HashMap<>();
        if (groups == null || !groups.isArray()) {
            return names;
        }
        for (JsonNode group : groups) {
            long id = group.path("id").asLong(0);
            String name = group.path("name").asText("").trim();
            if (id != 0 && !name.isEmpty()) {
                names.put(id, name);
            }
        }
        return names;
    }

    private static Map<Long, String> profileNames(JsonNode profiles) {
        Map<Long, String> names = new HashMap<>();
        if (profiles == null || !profiles.isArray()) {
            return names;
        }
        for (JsonNode profile : profiles) {
            long id = profile.path("id").asLong(0);
            String name = (profile.path("first_name").asText("") + " "
                            + profile.path("last_name").asText(""))
                    .trim();
            if (id != 0 && !name.isEmpty()) {
                names.put(id, name);
            }
        }
        return names;
    }

    private SourceCandidate mapItem(
            String sourceId, JsonNode item, Map<Long, String> profileNames, Map<Long, String> groupNames) {
        long ownerId = item.path("owner_id").asLong();
        long postId = item.path("id").asLong();
        String remotePostId = "wall" + ownerId + "_" + postId;
        String permalink = "https://vk.com/" + remotePostId;
        String text = item.path("text").asText("");
        boolean ads = item.path("marked_as_ads").asInt(0) == 1;
        boolean repost = item.has("copy_history")
                && item.path("copy_history").isArray()
                && !item.path("copy_history").isEmpty();
        List<Map<String, Object>> attachments = new ArrayList<>();
        List<String> canonical = new ArrayList<>();
        JsonNode atts = item.path("attachments");
        if (atts.isArray()) {
            for (JsonNode att : atts) {
                Map<String, Object> mapped = mapAttachment(att);
                Object cid = mapped.get("id");
                if (cid != null) {
                    canonical.add(cid.toString());
                }
                attachments.add(mapped);
            }
        }
        Instant publishedAt =
                item.has("date") ? Instant.ofEpochSecond(item.path("date").asLong()) : null;
        boolean signed = item.has("signer_id") && item.path("signer_id").asLong(0) != 0;
        String signerName = signed ? profileNames.get(item.path("signer_id").asLong()) : null;
        // wall.get filter=owner → group/page posts; from_id equals owner_id for community posts
        long fromId = item.path("from_id").asLong(ownerId);
        boolean fromGroup = fromId == ownerId || fromId < 0;
        Map<String, Object> raw = new LinkedHashMap<>();
        Map<String, Object> converted = objectMapper.convertValue(item, Map.class);
        if (converted != null) {
            raw.putAll(converted);
        }
        raw.put("source_text", text);
        raw.put("signed", signed);
        raw.put("is_pinned", item.path("is_pinned").asInt(0) == 1);
        raw.put("vk_post_id", postId);
        raw.put("vk_owner_id", ownerId);
        if (signerName != null && !signerName.isBlank()) {
            raw.put("signer_name", signerName);
        }
        String ownerKey = ownerId == 0 ? sourceId : Long.toString(ownerId);
        String communityName = communityName(ownerId, sourceId, groupNames);
        if (communityName != null) {
            raw.put("source_name", communityName);
            raw.put("group_name", communityName);
        }
        return new SourceCandidate(
                "vk",
                ownerKey,
                remotePostId,
                permalink,
                SourceNames.displayName(communityName, sourceId, raw, null),
                text,
                null,
                attachments,
                List.of(),
                canonical,
                ads,
                repost,
                publishedAt,
                signed,
                fromGroup,
                raw);
    }

    private static String communityName(long ownerId, String sourceId, Map<Long, String> groupNames) {
        if (groupNames == null || groupNames.isEmpty()) {
            return null;
        }
        if (ownerId != 0) {
            String byOwner = groupNames.get(Math.abs(ownerId));
            if (byOwner != null && !byOwner.isBlank()) {
                return byOwner;
            }
        }
        if (sourceId != null && sourceId.matches("-?\\d+")) {
            try {
                return groupNames.get(Math.abs(Long.parseLong(sourceId)));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * Normalizes one {@code wall.get} attachment into the map stored in {@code
     * grabber_items.attachments}: {@code type}, precise {@code kind}, canonical {@code id}, plus the
     * fields needed to re-reference or re-upload it ({@code owner_id}, {@code item_id}, {@code
     * access_key}, {@code url}, {@code title}, video privacy).
     */
    static Map<String, Object> mapAttachment(JsonNode att) {
        String type = att.path("type").asText("link");
        JsonNode payload = att.path(type);
        Map<String, Object> mapped = new LinkedHashMap<>();
        mapped.put("type", type);

        String owner = null;
        if (payload.hasNonNull("owner_id")) {
            owner = payload.path("owner_id").asText();
        } else if ("page".equals(type) && payload.hasNonNull("group_id")) {
            long groupId = Math.abs(payload.path("group_id").asLong());
            owner = groupId == 0 ? null : "-" + groupId;
        }
        if (owner != null && payload.hasNonNull("id")) {
            String itemId = payload.path("id").asText();
            mapped.put("id", type + owner + "_" + itemId);
            mapped.put("owner_id", owner);
            mapped.put("item_id", itemId);
        }
        String accessKey = payload.path("access_key").asText("");
        if (!accessKey.isBlank()) {
            mapped.put("access_key", accessKey);
        }
        String title = payload.path("title").asText("");
        if (!title.isBlank()) {
            mapped.put("title", title);
        }

        switch (type) {
            case "photo" -> {
                String best = bestPhotoUrl(payload);
                if (best != null) {
                    mapped.put("url", best);
                }
            }
            case "video", "clip", "short_video" -> {
                String videoType = payload.path("type").asText("");
                boolean clip = !"video".equals(type)
                        || videoType.toLowerCase(Locale.ROOT).contains("short")
                        || payload.path("is_short_video").asBoolean(false);
                if (clip) {
                    mapped.put("is_clip", true);
                    mapped.put("video_type", "short_video");
                }
                if (payload.path("is_private").asInt(0) == 1) {
                    mapped.put("is_private", true);
                }
                if (payload.hasNonNull("platform")) {
                    mapped.put("platform", payload.path("platform").asText());
                }
                if (payload.hasNonNull("duration")) {
                    mapped.put("duration", payload.path("duration").asInt());
                }
                String description = payload.path("description").asText("");
                if (!description.isBlank()) {
                    mapped.put("description", description);
                }
            }
            case "doc" -> {
                if (payload.hasNonNull("url")) {
                    mapped.put("url", payload.path("url").asText());
                }
                if (payload.hasNonNull("size")) {
                    mapped.put("size", payload.path("size").asLong());
                }
            }
            case "link", "article" -> {
                String url = payload.path("url").asText("");
                if (url.isBlank()) {
                    url = payload.path("view_url").asText("");
                }
                if (!url.isBlank()) {
                    mapped.put("url", url);
                }
            }
            default -> {
                if (payload.hasNonNull("url")) {
                    mapped.put("url", payload.path("url").asText());
                }
            }
        }
        mapped.put("kind", GrabbedAttachments.kindOf(mapped));
        return mapped;
    }

    private static String bestPhotoUrl(JsonNode photo) {
        String origUrl = photo.path("orig_photo").path("url").asText("");
        if (!origUrl.isBlank()) {
            return origUrl;
        }
        String best = null;
        long bestArea = -1;
        for (JsonNode size : photo.path("sizes")) {
            String url = size.path("url").asText(size.path("src").asText(""));
            if (url.isBlank()) {
                continue;
            }
            long area = size.path("width").asLong(0) * size.path("height").asLong(0);
            if (area > bestArea) {
                bestArea = area;
                best = url;
            }
        }
        if (best == null && photo.hasNonNull("url")) {
            best = photo.path("url").asText();
        }
        return best;
    }
}
