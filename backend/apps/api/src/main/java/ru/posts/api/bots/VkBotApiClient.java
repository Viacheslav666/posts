package ru.posts.api.bots;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import ru.posts.social.inbound.config.SocialInboundProperties;

/** Rate-limited VK API helper for community bots. */
@Component
@Profile("!openapi")
public class VkBotApiClient {

    private static final Logger log = LoggerFactory.getLogger(VkBotApiClient.class);

    private final RestClient restClient;
    private final RestClient absoluteClient;
    private final ObjectMapper objectMapper;
    private final String apiVersion;
    private final VkBotRateGate rateGate;

    public VkBotApiClient(SocialInboundProperties properties, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.apiVersion = properties.getVkApiVersion() == null ? "5.199" : properties.getVkApiVersion();
        String base = properties.getSocialBaseUrl() == null
                        || properties.getSocialBaseUrl().isBlank()
                ? "https://api.vk.com"
                : properties.getSocialBaseUrl();
        this.restClient = RestClient.builder().baseUrl(trim(base)).build();
        this.absoluteClient = RestClient.builder().build();
        this.rateGate = new VkBotRateGate();
    }

    VkBotApiClient(
            RestClient restClient,
            RestClient absoluteClient,
            ObjectMapper objectMapper,
            String apiVersion,
            VkBotRateGate rateGate) {
        this.restClient = restClient;
        this.absoluteClient = absoluteClient;
        this.objectMapper = objectMapper;
        this.apiVersion = apiVersion;
        this.rateGate = rateGate;
    }

    public VkBotRateGate rateGate() {
        return rateGate;
    }

    public JsonNode call(String method, Map<String, String> params, String accessToken) {
        String key = tokenKey(accessToken);
        if (!rateGate.allow(key)) {
            throw new VkBotApiException(
                    "VK cooldown active for " + method + ", wait "
                            + rateGate.remaining(key).toSeconds() + "s",
                    0);
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("access_token", accessToken);
        form.add("v", apiVersion);
        if (params != null) {
            params.forEach(form::add);
        }
        JsonNode body = restClient
                .post()
                .uri("/method/" + method)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        if (body == null) {
            throw new VkBotApiException("Empty VK response for " + method, 0);
        }
        JsonNode error = body.get("error");
        if (error != null && error.has("error_code")) {
            int code = error.path("error_code").asInt();
            String msg = error.path("error_msg").asText("VK error " + code);
            if (rateGate.isRateLimitCode(code)) {
                rateGate.onVkError(key, code);
                log.warn("VK rate limit method={} code={}", method, code);
            }
            throw new VkBotApiException(msg, code);
        }
        return body.path("response");
    }

    public JsonNode getJson(String url) {
        return absoluteClient
                .get()
                .uri(url)
                .header("User-Agent", "PostsVkBots/1.0")
                .retrieve()
                .body(JsonNode.class);
    }

    public String getText(String url) {
        return absoluteClient
                .get()
                .uri(url)
                .header("User-Agent", "PostsVkBots/1.0")
                .retrieve()
                .body(String.class);
    }

    public byte[] download(String url) {
        return absoluteClient.get().uri(url).retrieve().body(byte[].class);
    }

    public JsonNode uploadMultipart(String uploadUrl, String fieldName, String filename, byte[] bytes) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part(fieldName, new ByteArrayResource(bytes) {
                    @Override
                    public String getFilename() {
                        return filename;
                    }
                })
                .filename(filename);
        String raw = absoluteClient
                .post()
                .uri(uploadUrl)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(builder.build())
                .retrieve()
                .body(String.class);
        try {
            return objectMapper.readTree(raw == null ? "{}" : raw);
        } catch (Exception ex) {
            throw new VkBotApiException("VK upload response is not JSON", 0);
        }
    }

    static String tokenKey(String accessToken) {
        if (accessToken == null) {
            return "missing";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(accessToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (Exception ex) {
            return Integer.toHexString(accessToken.hashCode());
        }
    }

    private static String trim(String base) {
        if (base.endsWith("/")) {
            return base.substring(0, base.length() - 1);
        }
        return base;
    }

    public static class VkBotApiException extends RuntimeException {
        private final int errorCode;

        public VkBotApiException(String message, int errorCode) {
            super(message);
            this.errorCode = errorCode;
        }

        public int errorCode() {
            return errorCode;
        }
    }
}
