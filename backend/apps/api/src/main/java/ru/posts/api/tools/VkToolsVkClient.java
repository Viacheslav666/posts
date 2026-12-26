package ru.posts.api.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import ru.posts.api.channel.ChannelProperties;
import ru.posts.common.log.SecretRedactor;

/** VK API client for useful tools. Always uses the connected user token, never a grabber key. */
@Component
@Profile("!openapi")
public class VkToolsVkClient {

    private static final Logger log = LoggerFactory.getLogger(VkToolsVkClient.class);

    private final RestClient client;
    private final ChannelProperties channelProperties;
    private final VkToolsRateLimiter rateLimiter;
    private final VkToolsProperties properties;

    public VkToolsVkClient(
            ChannelProperties channelProperties, VkToolsRateLimiter rateLimiter, VkToolsProperties properties) {
        this.channelProperties = channelProperties;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.client = RestClient.builder()
                .baseUrl(trimSlash(channelProperties.vkApiBaseUrl()))
                .requestFactory(factory)
                .build();
    }

    public JsonNode call(String accessToken, String rateKey, String method, Map<String, String> params) {
        int attempt = 0;
        while (true) {
            rateLimiter.acquire(rateKey);
            JsonNode body = post(method, accessToken, params);
            if (body == null) {
                throw new VkToolsVkException(null, method, "Пустой ответ VK");
            }
            if (!body.has("error")) {
                return body.path("response");
            }
            JsonNode error = body.get("error");
            int code = error.path("error_code").asInt(0);
            String msg = error.path("error_msg").asText("ошибка VK");
            if (code == VkToolsVkException.CAPTCHA_NEEDED) {
                throw new VkToolsVkException(code, method, "VK запросил капчу. Задача остановлена.");
            }
            if (code == VkToolsVkException.FLOOD_CONTROL) {
                throw new VkToolsVkException(code, method, "Сработал flood-лимит VK. Задача остановлена.");
            }
            if (code == VkToolsVkException.RATE_LIMIT_REACHED) {
                throw new VkToolsVkException(
                        code, method, "Достигнут количественный лимит метода VK. Задача остановлена.");
            }
            if (code == VkToolsVkException.TOO_MANY_REQUESTS && attempt < properties.getMaxBackoffAttempts()) {
                rateLimiter.penalize(rateKey);
                rateLimiter.backoff(attempt);
                attempt++;
                continue;
            }
            throw new VkToolsVkException(code == 0 ? null : code, method, msg);
        }
    }

    private JsonNode post(String method, String accessToken, Map<String, String> params) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("access_token", accessToken);
        fields.put("v", channelProperties.vkApiVersion());
        if (params != null) {
            fields.putAll(params);
        }
        try {
            return client.post()
                    .uri("/method/" + method)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form(fields))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RuntimeException ex) {
            log.warn("VK tools call {} failed: {}", method, SecretRedactor.redact(ex.toString()));
            throw new VkToolsVkException(null, method, "Сеть VK недоступна");
        }
    }

    private static String form(Map<String, String> fields) {
        StringJoiner joiner = new StringJoiner("&");
        fields.forEach((key, value) -> joiner.add(encode(key) + "=" + encode(value == null ? "" : value)));
        return joiner.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String trimSlash(String url) {
        if (url == null || url.isBlank()) {
            return "https://api.vk.com";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
