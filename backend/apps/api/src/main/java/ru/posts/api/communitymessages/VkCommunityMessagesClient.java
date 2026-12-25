package ru.posts.api.communitymessages;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import ru.posts.api.channel.ChannelProperties;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.common.log.SecretRedactor;
import ru.posts.social.api.ApiCallThrottle;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.SocialApiException;

/**
 * VK API client for community inbox methods. Uses a dedicated community token and never reads or
 * writes publishing channel credentials.
 */
@Component
public class VkCommunityMessagesClient {

    private static final Logger log = LoggerFactory.getLogger(VkCommunityMessagesClient.class);
    private static final int MAX_ATTEMPTS = 4;

    private final RestClient vkClient;
    private final ChannelProperties properties;
    private final ApiCallThrottle vkThrottle;
    private final LongConsumer sleeper;

    @Autowired
    public VkCommunityMessagesClient(ChannelProperties properties, ObjectProvider<ApiCallThrottle> vkThrottle) {
        this(
                properties,
                vkThrottle == null ? ApiCallThrottle.NONE : vkThrottle.getIfAvailable(() -> ApiCallThrottle.NONE),
                millis -> {
                    try {
                        Thread.sleep(millis);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new ApiException(
                                HttpStatus.SERVICE_UNAVAILABLE, ProblemCodes.RATE_LIMITED, "Запрос к VK прерван");
                    }
                });
    }

    VkCommunityMessagesClient(ChannelProperties properties, ApiCallThrottle vkThrottle, LongConsumer sleeper) {
        this.properties = properties;
        this.vkThrottle = vkThrottle == null ? ApiCallThrottle.NONE : vkThrottle;
        this.sleeper = sleeper == null ? millis -> {} : sleeper;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.vkClient = RestClient.builder()
                .baseUrl(trimSlash(properties.vkApiBaseUrl()))
                .requestFactory(factory)
                .build();
    }

    public JsonNode call(String accessToken, String method, Map<String, String> params, String rateLimitKey) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (params != null) {
            fields.putAll(params);
        }
        fields.put("access_token", accessToken == null ? "" : accessToken);
        fields.put("v", properties.vkApiVersion());

        ApiException lastRateLimit = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            acquire(rateLimitKey, method);
            JsonNode body = invoke(method, fields);
            if (body == null) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, ProblemCodes.VALIDATION_FAILED, "Пустой ответ VK");
            }
            if (!body.has("error")) {
                return body.path("response");
            }
            JsonNode error = body.get("error");
            int code = error.path("error_code").asInt(0);
            String message = SecretRedactor.redact(error.path("error_msg").asText(""));
            if (isRetryableRateLimit(code) && attempt < MAX_ATTEMPTS) {
                long waitMs = 300L * (1L << (attempt - 1));
                log.warn("VK {} rate/captcha code={} attempt={}, wait {} ms", method, code, attempt, waitMs);
                sleeper.accept(waitMs);
                lastRateLimit = rateLimited();
                continue;
            }
            throw mapError(method, code, message);
        }
        throw lastRateLimit == null ? rateLimited() : lastRateLimit;
    }

    static boolean isRetryableRateLimit(int code) {
        return code == 6 || code == 9 || code == 14 || code == 29;
    }

    private JsonNode invoke(String method, Map<String, String> fields) {
        try {
            if (properties.vkIdMode()) {
                MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
                fields.forEach(form::add);
                return vkClient.post()
                        .uri("/method/" + method)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form)
                        .retrieve()
                        .body(JsonNode.class);
            }
            return vkClient.get()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path("/method/" + method);
                        fields.forEach(builder::queryParam);
                        return builder.build();
                    })
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    ProblemCodes.VALIDATION_FAILED,
                    "VK недоступен: HTTP " + ex.getStatusCode().value());
        } catch (RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, ProblemCodes.VALIDATION_FAILED, "Не удалось вызвать VK API");
        }
    }

    private void acquire(String rateLimitKey, String method) {
        ChannelContext ctx = throttleContext(rateLimitKey);
        try {
            vkThrottle.beforeMethod(ctx, method);
        } catch (SocialApiException ex) {
            if (ex.errorClass() != ErrorClass.RATE_LIMITED) {
                throw ex;
            }
            throw rateLimited();
        }
    }

    private static ChannelContext throttleContext(String rateLimitKey) {
        if (rateLimitKey == null || rateLimitKey.isBlank()) {
            return new ChannelContext(null, null, "vk-community-messages", null, Network.VK);
        }
        return new ChannelContext(null, null, rateLimitKey, null, Network.VK);
    }

    private static ApiException mapError(String method, int code, String message) {
        if (isRetryableRateLimit(code)) {
            return rateLimited();
        }
        if (code == 5 || code == 27 || code == 28) {
            return new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.INVALID_TOKEN,
                    "Ключ сообщества недействителен. Создайте новый ключ с правом messages.");
        }
        if (code == 15) {
            return new ApiException(
                    HttpStatus.FORBIDDEN,
                    ProblemCodes.INSUFFICIENT_PERMISSIONS,
                    "У ключа сообщества нет права messages.");
        }
        String detail = message == null || message.isBlank() ? method : message;
        return new ApiException(HttpStatus.BAD_GATEWAY, ProblemCodes.VALIDATION_FAILED, "Ошибка VK: " + detail);
    }

    private static ApiException rateLimited() {
        return new ApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                ProblemCodes.RATE_LIMITED,
                "VK ограничил частоту запросов. Повторите через несколько секунд.");
    }

    private static String trimSlash(String url) {
        if (url == null || url.isBlank()) {
            return "http://127.0.0.1:8090";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
