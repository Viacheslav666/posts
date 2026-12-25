package ru.posts.autopub.vk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.posts.autopub.AutopubProperties;
import ru.posts.autopub.http.AutopubHttpException;

/** Thin VK API caller used by autopub modules (members, wall, photos, stats). */
public class AutopubVkClient {

    private final AutopubProperties properties;
    private final ObjectMapper mapper;
    private final HttpClient httpClient;

    public AutopubVkClient(AutopubProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(100, properties.getConnectTimeoutMs())))
                .build();
    }

    public JsonNode call(String method, String token, Map<String, String> params) {
        try {
            StringBuilder form = new StringBuilder();
            form.append("access_token=").append(enc(token == null ? "" : token));
            form.append("&v=").append(enc(properties.getVkApiVersion()));
            if (params != null) {
                for (Map.Entry<String, String> entry : params.entrySet()) {
                    form.append('&').append(enc(entry.getKey())).append('=').append(enc(entry.getValue()));
                }
            }
            String base = properties.getVkBaseUrl().replaceAll("/$", "");
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/method/" + method))
                    .timeout(Duration.ofMillis(Math.max(500, properties.getReadTimeoutMs())))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form.toString()))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode body = mapper.readTree(response.body() == null ? "{}" : response.body());
            if (body.has("error")) {
                String message = body.path("error").path("error_msg").asText("VK error");
                throw new AutopubHttpException("VK " + method + ": " + message);
            }
            return body.path("response");
        } catch (AutopubHttpException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AutopubHttpException("VK request interrupted", ex);
        } catch (Exception ex) {
            throw new AutopubHttpException("VK request failed: " + ex.getMessage(), ex);
        }
    }

    public List<Map<String, Object>> groupMembersWithBirthdays(String token, String groupId, int maxPages) {
        List<Map<String, Object>> members = new ArrayList<>();
        int offset = 0;
        int pages = Math.max(1, Math.min(maxPages, 20));
        for (int page = 0; page < pages; page++) {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("group_id", groupId);
            params.put("fields", "bdate,first_name,last_name");
            params.put("count", "1000");
            params.put("offset", String.valueOf(offset));
            JsonNode response = call("groups.getMembers", token, params);
            JsonNode items = response.path("items");
            if (!items.isArray() || items.isEmpty()) {
                break;
            }
            for (JsonNode item : items) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", item.path("id").asLong());
                row.put("first_name", item.path("first_name").asText(""));
                row.put("last_name", item.path("last_name").asText(""));
                row.put("bdate", item.path("bdate").asText(""));
                members.add(row);
            }
            offset += items.size();
            if (items.size() < 1000) {
                break;
            }
        }
        return members;
    }

    public List<Map<String, Object>> wallPosts(String token, String ownerId, int count) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("owner_id", ownerId);
        params.put("count", String.valueOf(Math.max(1, Math.min(count, 50))));
        params.put("filter", "owner");
        JsonNode response = call("wall.get", token, params);
        List<Map<String, Object>> posts = new ArrayList<>();
        for (JsonNode item : response.path("items")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", item.path("id").asLong());
            row.put("owner_id", item.path("owner_id").asLong());
            row.put("text", item.path("text").asText(""));
            row.put("views", item.path("views").path("count").asInt(0));
            row.put("likes", item.path("likes").path("count").asInt(0));
            row.put("reposts", item.path("reposts").path("count").asInt(0));
            row.put("comments", item.path("comments").path("count").asInt(0));
            List<String> photos = new ArrayList<>();
            for (JsonNode att : item.path("attachments")) {
                if ("photo".equals(att.path("type").asText())) {
                    JsonNode photo = att.path("photo");
                    photos.add("photo" + photo.path("owner_id").asLong() + "_"
                            + photo.path("id").asLong());
                }
            }
            row.put("photos", photos);
            posts.add(row);
        }
        return posts;
    }

    public List<String> albumPhotos(String token, String ownerId, String albumId, int count) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("owner_id", ownerId);
        params.put("album_id", albumId);
        params.put("count", String.valueOf(Math.max(1, Math.min(count, 1000))));
        JsonNode response = call("photos.get", token, params);
        List<String> photos = new ArrayList<>();
        for (JsonNode item : response.path("items")) {
            photos.add("photo" + item.path("owner_id").asLong() + "_"
                    + item.path("id").asLong());
        }
        return photos;
    }

    public Map<String, Integer> communityStats(String token, String groupId) {
        Map<String, Integer> stats = new LinkedHashMap<>();
        stats.put("views", 0);
        stats.put("likes", 0);
        stats.put("reposts", 0);
        stats.put("comments", 0);
        stats.put("members", 0);
        try {
            Map<String, String> groupParams = new LinkedHashMap<>();
            groupParams.put("group_id", groupId);
            groupParams.put("fields", "members_count");
            JsonNode groups = call("groups.getById", token, groupParams);
            JsonNode first =
                    groups.isArray() ? groups.path(0) : groups.path("groups").path(0);
            stats.put("members", first.path("members_count").asInt(0));
        } catch (RuntimeException ignored) {
            // keep zeros
        }
        try {
            List<Map<String, Object>> posts = wallPosts(token, "-" + groupId.replace("-", ""), 20);
            int views = 0;
            int likes = 0;
            int reposts = 0;
            int comments = 0;
            for (Map<String, Object> post : posts) {
                views += intVal(post.get("views"));
                likes += intVal(post.get("likes"));
                reposts += intVal(post.get("reposts"));
                comments += intVal(post.get("comments"));
            }
            stats.put("views", views);
            stats.put("likes", likes);
            stats.put("reposts", reposts);
            stats.put("comments", comments);
        } catch (RuntimeException ignored) {
            // keep zeros
        }
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("group_id", groupId.replace("-", ""));
            params.put("interval", "day");
            params.put("intervals_count", "1");
            JsonNode response = call("stats.get", token, params);
            if (response.isArray() && !response.isEmpty()) {
                JsonNode day = response.get(0);
                int visitors = day.path("visitors").path("views").asInt(stats.get("views"));
                stats.put("views", visitors);
            }
        } catch (RuntimeException ignored) {
            // stats.get may be unavailable for the token
        }
        return stats;
    }

    private static int intVal(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return 0;
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
