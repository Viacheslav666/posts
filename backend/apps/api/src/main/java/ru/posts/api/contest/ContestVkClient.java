package ru.posts.api.contest;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import ru.posts.api.channel.ChannelProperties;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.contests.VkRateLimitGuard;
import ru.posts.social.api.ApiCallThrottle;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.SocialApiException;

/** VK API helper for contests. Honors local throttle and VK errors 6 / 9 / 29 with cooldown. */
@Component
@Profile("!openapi")
public class ContestVkClient {

    private static final Logger log = LoggerFactory.getLogger(ContestVkClient.class);
    private static final int MAX_RETRIES = 3;
    private static final int PAGE = 100;
    private static final int MAX_PAGES = 20;

    private final RestClient restClient;
    private final ChannelProperties properties;
    private final ApiCallThrottle throttle;
    private final VkRateLimitGuard rateLimitGuard;

    public ContestVkClient(ChannelProperties properties, ObjectProvider<ApiCallThrottle> throttle) {
        this.properties = properties;
        this.throttle = throttle == null ? ApiCallThrottle.NONE : throttle.getIfAvailable(() -> ApiCallThrottle.NONE);
        this.rateLimitGuard = new VkRateLimitGuard();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.restClient = RestClient.builder()
                .baseUrl(trimSlash(properties.vkApiBaseUrl()))
                .requestFactory(factory)
                .build();
    }

    public JsonNode call(String method, Map<String, String> params, String accessToken, String rateLimitKey) {
        int attempt = 0;
        while (true) {
            try {
                rateLimitGuard.await(rateLimitKey);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE, ProblemCodes.RATE_LIMITED, "VK call interrupted");
            }
            acquire(rateLimitKey, method);
            JsonNode body = post(method, params, accessToken);
            Integer error = errorCode(body);
            if (error == null) {
                return body;
            }
            if (VkRateLimitGuard.isRateLimit(error) && attempt < MAX_RETRIES) {
                Duration wait = rateLimitGuard.backoff(error, attempt);
                rateLimitGuard.cooldown(rateLimitKey, wait);
                log.info("VK {} rate limited code={} waitMs={}", method, error, wait.toMillis());
                attempt++;
                continue;
            }
            if (VkRateLimitGuard.isRateLimit(error)) {
                throw new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        ProblemCodes.RATE_LIMITED,
                        "Слишком много запросов к VK. Повторите позже.");
            }
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY, ProblemCodes.CONFLICT, "VK API error " + error + " on " + method);
        }
    }

    public boolean isMember(String groupId, long userId, String token, String rateLimitKey) {
        JsonNode body = call(
                "groups.isMember",
                Map.of("group_id", absoluteGroupId(groupId), "user_id", Long.toString(userId)),
                token,
                rateLimitKey);
        JsonNode response = body.path("response");
        if (response.isNumber()) {
            return response.asInt() == 1;
        }
        return response.path("member").asInt(0) == 1;
    }

    public boolean hasReposted(long ownerId, long postId, long userId, String token, String rateLimitKey) {
        int offset = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode body = call(
                    "wall.getReposts",
                    Map.of(
                            "owner_id",
                            Long.toString(ownerId),
                            "post_id",
                            Long.toString(postId),
                            "offset",
                            Integer.toString(offset),
                            "count",
                            Integer.toString(PAGE)),
                    token,
                    rateLimitKey);
            JsonNode items = body.path("response").path("items");
            if (!items.isArray() || items.isEmpty()) {
                return false;
            }
            for (JsonNode item : items) {
                if (item.path("from_id").asLong() == userId) {
                    return true;
                }
            }
            if (items.size() < PAGE) {
                return false;
            }
            offset += items.size();
        }
        return false;
    }

    public void createComment(
            long ownerId, long postId, Long replyTo, String message, String token, String rateLimitKey) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("owner_id", Long.toString(ownerId));
        params.put("post_id", Long.toString(postId));
        params.put("from_group", "1");
        params.put("message", message);
        if (replyTo != null) {
            params.put("reply_to_comment", Long.toString(replyTo));
        }
        call("wall.createComment", params, token, rateLimitKey);
    }

    public List<Long> likes(long ownerId, long postId, String token, String rateLimitKey) {
        return paginateIds(
                "likes.getList",
                Map.of("type", "post", "owner_id", Long.toString(ownerId), "item_id", Long.toString(postId)),
                token,
                rateLimitKey,
                true);
    }

    public List<Long> reposts(long ownerId, long postId, String token, String rateLimitKey) {
        List<Long> ids = new ArrayList<>();
        int offset = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode body = call(
                    "wall.getReposts",
                    Map.of(
                            "owner_id",
                            Long.toString(ownerId),
                            "post_id",
                            Long.toString(postId),
                            "offset",
                            Integer.toString(offset),
                            "count",
                            Integer.toString(PAGE)),
                    token,
                    rateLimitKey);
            JsonNode items = body.path("response").path("items");
            if (!items.isArray() || items.isEmpty()) {
                break;
            }
            for (JsonNode item : items) {
                long fromId = item.path("from_id").asLong();
                if (fromId > 0) {
                    ids.add(fromId);
                }
            }
            if (items.size() < PAGE) {
                break;
            }
            offset += items.size();
        }
        return ids;
    }

    public List<Long> commentAuthors(long ownerId, long postId, String token, String rateLimitKey) {
        List<Long> ids = new ArrayList<>();
        int offset = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode body = call(
                    "wall.getComments",
                    Map.of(
                            "owner_id",
                            Long.toString(ownerId),
                            "post_id",
                            Long.toString(postId),
                            "offset",
                            Integer.toString(offset),
                            "count",
                            Integer.toString(PAGE),
                            "need_likes",
                            "0"),
                    token,
                    rateLimitKey);
            JsonNode items = body.path("response").path("items");
            if (!items.isArray() || items.isEmpty()) {
                break;
            }
            for (JsonNode item : items) {
                long fromId = item.path("from_id").asLong();
                if (fromId > 0) {
                    ids.add(fromId);
                }
            }
            if (items.size() < PAGE) {
                break;
            }
            offset += items.size();
        }
        return ids;
    }

    public List<Long> members(String groupId, String token, String rateLimitKey) {
        return paginateIds(
                "groups.getMembers", Map.of("group_id", absoluteGroupId(groupId)), token, rateLimitKey, true);
    }

    private List<Long> paginateIds(
            String method, Map<String, String> base, String token, String rateLimitKey, boolean numericItems) {
        List<Long> ids = new ArrayList<>();
        int offset = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            Map<String, String> params = new LinkedHashMap<>(base);
            params.put("offset", Integer.toString(offset));
            params.put("count", Integer.toString(PAGE));
            JsonNode body = call(method, params, token, rateLimitKey);
            JsonNode items = body.path("response").path("items");
            if (!items.isArray() || items.isEmpty()) {
                break;
            }
            for (JsonNode item : items) {
                long id = numericItems && item.isNumber()
                        ? item.asLong()
                        : item.path("id").asLong(item.asLong());
                if (id > 0) {
                    ids.add(id);
                }
            }
            if (items.size() < PAGE) {
                break;
            }
            offset += items.size();
        }
        return ids;
    }

    private JsonNode post(String method, Map<String, String> params, String accessToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("access_token", accessToken);
        form.add("v", properties.vkApiVersion());
        params.forEach(form::add);
        JsonNode body = restClient
                .post()
                .uri("/method/" + method)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        return body == null ? com.fasterxml.jackson.databind.node.MissingNode.getInstance() : body;
    }

    private void acquire(String rateLimitKey, String method) {
        try {
            throttle.beforeMethod(context(rateLimitKey), method);
        } catch (SocialApiException ex) {
            if (ex.errorClass() != ErrorClass.RATE_LIMITED) {
                throw ex;
            }
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ProblemCodes.RATE_LIMITED,
                    "Слишком много запросов к VK. Повторите через несколько секунд.");
        }
    }

    private static ChannelContext context(String rateLimitKey) {
        if (rateLimitKey == null || rateLimitKey.isBlank()) {
            return new ChannelContext(null, null, null, null, Network.VK);
        }
        return new ChannelContext(null, null, rateLimitKey, null, Network.VK);
    }

    private static Integer errorCode(JsonNode body) {
        if (body != null && body.has("error")) {
            int code = body.path("error").path("error_code").asInt(0);
            return code == 0 ? null : code;
        }
        return null;
    }

    static String absoluteGroupId(String groupId) {
        if (groupId == null) {
            return "";
        }
        return groupId.startsWith("-") ? groupId.substring(1) : groupId;
    }

    private static String trimSlash(String url) {
        if (url == null || url.isBlank()) {
            return "https://api.vk.com";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
