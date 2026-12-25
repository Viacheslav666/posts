package ru.posts.cover.vk;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import ru.posts.cover.ssrf.CoverSsrfGuard;

/**
 * VK client for cover data and {@code photos.getOwnerCoverPhotoUploadServer} /
 * {@code photos.saveOwnerCoverPhoto}. Honors VK errors 6 / 9 / 29 with backoff and a per-token
 * cooldown so scheduled jobs never hammer the API.
 */
public class CoverVkClient {

    private static final Duration MIN_METHOD_GAP = Duration.ofMillis(350);

    private final RestClient restClient;
    private final RestClient absoluteClient;
    private final String apiVersion;
    private final ConcurrentHashMap<String, Instant> cooldownUntil = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> lastCallAt = new ConcurrentHashMap<>();

    public CoverVkClient(String baseUrl, String apiVersion) {
        this.apiVersion = apiVersion == null || apiVersion.isBlank() ? "5.199" : apiVersion;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(20));
        String normalized = baseUrl == null || baseUrl.isBlank()
                ? "https://api.vk.com"
                : (baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl);
        this.restClient =
                RestClient.builder().baseUrl(normalized).requestFactory(factory).build();
        this.absoluteClient = RestClient.builder().requestFactory(factory).build();
    }

    public CoverVkModels.GroupStats groupStats(String groupId, String accessToken) {
        MultiValueMap<String, String> form = baseForm(accessToken);
        form.add("group_id", stripMinus(groupId));
        form.add("fields", "members_count,counters");
        JsonNode response = call("groups.getById", form, accessToken).path("response");
        JsonNode group = firstGroup(response);
        int members = group.path("members_count").asInt(0);
        JsonNode counters = group.path("counters");
        int views = counters.path("clips_views").asInt(counters.path("albums").asInt(0));
        int posts = counters.path("topics").asInt(0);
        if (posts == 0) {
            posts = wallCount(groupId, accessToken);
        }
        return new CoverVkModels.GroupStats(members, views, posts);
    }

    public CoverVkModels.SubscriberSnapshot latestSubscriber(String groupId, String accessToken) {
        MultiValueMap<String, String> form = baseForm(accessToken);
        form.add("group_id", stripMinus(groupId));
        form.add("sort", "time_desc");
        form.add("count", "1");
        form.add("fields", "photo_200,first_name,last_name");
        JsonNode items =
                call("groups.getMembers", form, accessToken).path("response").path("items");
        if (items.isArray() && !items.isEmpty()) {
            JsonNode user = items.get(0);
            String name = (user.path("first_name").asText("") + " "
                            + user.path("last_name").asText(""))
                    .trim();
            return new CoverVkModels.SubscriberSnapshot(
                    name.isBlank() ? "Подписчик" : name, user.path("photo_200").asText(null));
        }
        return topActive(groupId, accessToken);
    }

    public void uploadCover(String groupId, String accessToken, byte[] pngBytes) {
        MultiValueMap<String, String> serverForm = baseForm(accessToken);
        serverForm.add("group_id", stripMinus(groupId));
        serverForm.add("crop_x", "0");
        serverForm.add("crop_y", "0");
        serverForm.add("crop_x2", "1920");
        serverForm.add("crop_y2", "768");
        JsonNode server = call("photos.getOwnerCoverPhotoUploadServer", serverForm, accessToken);
        String uploadUrl = server.path("response").path("upload_url").asText(null);
        if (uploadUrl == null || uploadUrl.isBlank()) {
            throw new CoverVkException("VK missing upload_url", null, null, false);
        }
        URI uploadUri = URI.create(uploadUrl);
        if (!isLocalOrVkUpload(uploadUri)) {
            CoverSsrfGuard.validateUri(uploadUri, CoverSsrfGuard.HostResolver.SYSTEM);
        }
        MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
        multipart.add("photo", new ByteArrayResource(pngBytes) {
            @Override
            public String getFilename() {
                return "cover.png";
            }
        });
        JsonNode uploaded;
        try {
            uploaded = absoluteClient
                    .post()
                    .uri(uploadUri)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(multipart)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            throw new CoverVkException(
                    "VK cover upload failed: " + ex.getStatusCode(), null, Duration.ofMinutes(1), false);
        }
        if (uploaded == null) {
            throw new CoverVkException("VK cover upload empty response", null, null, false);
        }
        MultiValueMap<String, String> saveForm = baseForm(accessToken);
        saveForm.add("hash", uploaded.path("hash").asText(""));
        saveForm.add("photo", uploaded.path("photo").asText(""));
        if (uploaded.hasNonNull("server")) {
            saveForm.add("server", uploaded.path("server").asText());
        }
        call("photos.saveOwnerCoverPhoto", saveForm, accessToken);
    }

    public byte[] downloadPhoto(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        CoverSsrfGuard.validateHttpUrl(url);
        try {
            return absoluteClient.get().uri(URI.create(url)).retrieve().body(byte[].class);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private CoverVkModels.SubscriberSnapshot topActive(String groupId, String accessToken) {
        try {
            MultiValueMap<String, String> wall = baseForm(accessToken);
            wall.add("owner_id", ownerId(groupId));
            wall.add("count", "1");
            JsonNode posts =
                    call("wall.get", wall, accessToken).path("response").path("items");
            if (!posts.isArray() || posts.isEmpty()) {
                return new CoverVkModels.SubscriberSnapshot("Подписчик", null);
            }
            String postId = posts.get(0).path("id").asText();
            MultiValueMap<String, String> comments = baseForm(accessToken);
            comments.add("owner_id", ownerId(groupId));
            comments.add("post_id", postId);
            comments.add("count", "1");
            comments.add("sort", "desc");
            comments.add("extended", "1");
            comments.add("fields", "photo_200");
            JsonNode body = call("wall.getComments", comments, accessToken).path("response");
            JsonNode profiles = body.path("profiles");
            if (profiles.isArray() && !profiles.isEmpty()) {
                JsonNode user = profiles.get(0);
                String name = (user.path("first_name").asText("") + " "
                                + user.path("last_name").asText(""))
                        .trim();
                return new CoverVkModels.SubscriberSnapshot(
                        name.isBlank() ? "Подписчик" : name,
                        user.path("photo_200").asText(null));
            }
        } catch (CoverVkException ex) {
            if (ex.rateLimited()) {
                throw ex;
            }
        }
        return new CoverVkModels.SubscriberSnapshot("Подписчик", null);
    }

    private int wallCount(String groupId, String accessToken) {
        try {
            MultiValueMap<String, String> form = baseForm(accessToken);
            form.add("owner_id", ownerId(groupId));
            form.add("count", "1");
            return call("wall.get", form, accessToken)
                    .path("response")
                    .path("count")
                    .asInt(0);
        } catch (CoverVkException ex) {
            if (ex.rateLimited()) {
                throw ex;
            }
            return 0;
        }
    }

    private JsonNode call(String method, MultiValueMap<String, String> form, String accessToken) {
        String key = accessToken == null ? "anon" : Integer.toHexString(accessToken.hashCode());
        Instant now = Instant.now();
        Instant cool = cooldownUntil.get(key);
        if (cool != null && cool.isAfter(now)) {
            throw new CoverVkException("VK cooldown active", 6, Duration.between(now, cool), true);
        }
        Instant last = lastCallAt.get(key);
        if (last != null) {
            long waitMs =
                    MIN_METHOD_GAP.toMillis() - Duration.between(last, now).toMillis();
            if (waitMs > 0) {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        lastCallAt.put(key, Instant.now());
        JsonNode body;
        try {
            body = restClient
                    .post()
                    .uri("/method/" + method)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            throw new CoverVkException("VK HTTP " + ex.getStatusCode(), null, Duration.ofSeconds(5), false);
        }
        if (body == null) {
            throw new CoverVkException("VK empty response for " + method, null, null, false);
        }
        if (body.has("error")) {
            int code = body.path("error").path("error_code").asInt(0);
            String msg = body.path("error").path("error_msg").asText("vk error");
            Duration retry = CoverVkException.retryAfterFor(code);
            if (retry != null) {
                cooldownUntil.put(key, Instant.now().plus(retry));
                throw new CoverVkException("VK " + method + " rate limited: " + msg, code, retry, true);
            }
            throw new CoverVkException("VK " + method + " failed: " + msg, code, null, false);
        }
        return body;
    }

    private MultiValueMap<String, String> baseForm(String accessToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("access_token", accessToken == null ? "" : accessToken);
        form.add("v", apiVersion);
        return form;
    }

    private static JsonNode firstGroup(JsonNode response) {
        if (response.isArray() && !response.isEmpty()) {
            return response.get(0);
        }
        if (response.has("groups")
                && response.path("groups").isArray()
                && !response.path("groups").isEmpty()) {
            return response.path("groups").get(0);
        }
        return response;
    }

    private static String stripMinus(String groupId) {
        if (groupId == null) {
            return "";
        }
        return groupId.startsWith("-") ? groupId.substring(1) : groupId;
    }

    private static String ownerId(String groupId) {
        String stripped = stripMinus(groupId);
        return stripped.isBlank() ? groupId : "-" + stripped;
    }

    private static boolean isLocalOrVkUpload(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT);
        return host.equals("localhost")
                || host.equals("127.0.0.1")
                || host.endsWith(".vk.com")
                || host.endsWith(".userapi.com")
                || host.equals("vk.com")
                || host.endsWith(".vk.me");
    }

    Map<String, Instant> cooldownSnapshot() {
        return Map.copyOf(cooldownUntil);
    }
}
