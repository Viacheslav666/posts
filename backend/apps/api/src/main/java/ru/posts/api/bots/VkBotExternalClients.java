package ru.posts.api.bots;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Wikipedia, Open-Meteo, AI and TTS helpers with a short in-memory cache. */
@Component
@Profile("!openapi")
public class VkBotExternalClients {

    private final VkBotApiClient vk;
    private final RestClient restClient;
    private final String envAiKey;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public VkBotExternalClients(VkBotApiClient vk, @Value("${posts.bots.ai-api-key:}") String envAiKey) {
        this.vk = vk;
        this.restClient = RestClient.builder().build();
        this.envAiKey = envAiKey == null ? "" : envAiKey;
    }

    public String wikipediaSummary(String query) {
        if (query == null || query.isBlank()) {
            return "Напишите запрос так: /wiki Байкал";
        }
        String cached = cached("wiki:" + query);
        if (cached != null) {
            return cached;
        }
        String encoded = URLEncoder.encode(query.trim().replace(' ', '_'), StandardCharsets.UTF_8);
        JsonNode body = vk.getJson("https://ru.wikipedia.org/api/rest_v1/page/summary/" + encoded);
        if (body == null || body.path("extract").asText("").isBlank()) {
            return "Ничего не нашлось в Википедии по запросу «" + query.trim() + "».";
        }
        String title = body.path("title").asText(query.trim());
        String extract = body.path("extract").asText();
        String url = body.path("content_urls").path("desktop").path("page").asText("");
        String text = title + "\n\n" + extract + (url.isBlank() ? "" : "\n\n" + url);
        put("wiki:" + query, text);
        return text;
    }

    public String weather(String city, String defaultCity) {
        String resolved = city == null || city.isBlank() ? defaultCity : city.trim();
        if (resolved == null || resolved.isBlank()) {
            return "Напишите город так: /weather Казань";
        }
        String cached = cached("weather:" + resolved.toLowerCase(Locale.ROOT));
        if (cached != null) {
            return cached;
        }
        String geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name="
                + URLEncoder.encode(resolved, StandardCharsets.UTF_8)
                + "&count=1&language=ru&format=json";
        JsonNode geo = vk.getJson(geoUrl);
        JsonNode first = geo == null ? null : geo.path("results").path(0);
        if (first == null || first.isMissingNode() || first.isEmpty()) {
            return "Не удалось найти город «" + resolved + "».";
        }
        double lat = first.path("latitude").asDouble();
        double lon = first.path("longitude").asDouble();
        String name = first.path("name").asText(resolved);
        String forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude="
                + lat
                + "&longitude="
                + lon
                + "&current=temperature_2m,weather_code,wind_speed_10m&timezone=auto";
        JsonNode forecast = vk.getJson(forecastUrl);
        JsonNode current = forecast == null ? null : forecast.path("current");
        if (current == null || current.isMissingNode()) {
            return "Сервис погоды временно недоступен.";
        }
        String text = "Погода: "
                + name
                + "\nТемпература: "
                + current.path("temperature_2m").asText("?")
                + " °C\nВетер: "
                + current.path("wind_speed_10m").asText("?")
                + " км/ч\nКод погоды: "
                + current.path("weather_code").asText("?");
        put("weather:" + resolved.toLowerCase(Locale.ROOT), text);
        return text;
    }

    public String aiReply(Map<String, Object> config, String userText, String userApiKey) {
        String apiKey = userApiKey != null && !userApiKey.isBlank() ? userApiKey : envAiKey;
        if (apiKey == null || apiKey.isBlank()) {
            return "AI-ключ не задан. Добавьте ключ в настройках бота или в переменной окружения.";
        }
        String provider = string(config, "provider", "openai");
        String model = string(config, "model", "gpt-4o-mini");
        String system = string(config, "systemPrompt", "Отвечай кратко на русском.");
        String base = string(config, "baseUrl", defaultBase(provider));
        try {
            Map<String, Object> payload = Map.of(
                    "model",
                    model,
                    "messages",
                    java.util.List.of(
                            Map.of("role", "system", "content", system),
                            Map.of("role", "user", "content", userText == null ? "" : userText)));
            JsonNode body = restClient
                    .post()
                    .uri(trim(base) + "/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(payload)
                    .retrieve()
                    .body(JsonNode.class);
            String content = body == null
                    ? ""
                    : body.path("choices")
                            .path(0)
                            .path("message")
                            .path("content")
                            .asText("");
            return content.isBlank() ? "Не удалось получить ответ модели." : content.trim();
        } catch (RuntimeException ex) {
            return "AI-провайдер временно недоступен.";
        }
    }

    public byte[] synthesize(String text, String provider) {
        String resolved = provider == null || provider.isBlank() ? "free" : provider;
        if (text == null || text.isBlank()) {
            return new byte[0];
        }
        if ("free".equals(resolved)) {
            try {
                String url = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=ru&q="
                        + URLEncoder.encode(
                                text.length() > 180 ? text.substring(0, 180) : text, StandardCharsets.UTF_8);
                byte[] audio = vk.download(url);
                return audio == null ? new byte[0] : audio;
            } catch (RuntimeException ex) {
                return new byte[0];
            }
        }
        return new byte[0];
    }

    public String envAiKey() {
        return envAiKey;
    }

    private String cached(String key) {
        CacheEntry entry = cache.get(key);
        if (entry == null || entry.expiresAt < System.currentTimeMillis()) {
            cache.remove(key);
            return null;
        }
        return entry.value;
    }

    private void put(String key, String value) {
        cache.put(key, new CacheEntry(value, System.currentTimeMillis() + 10 * 60_000L));
    }

    private static String defaultBase(String provider) {
        if ("openrouter".equalsIgnoreCase(provider)) {
            return "https://openrouter.ai/api/v1";
        }
        return "https://api.openai.com/v1";
    }

    static String string(Map<String, Object> config, String key, String fallback) {
        if (config == null || !config.containsKey(key) || config.get(key) == null) {
            return fallback;
        }
        String value = String.valueOf(config.get(key)).trim();
        return value.isEmpty() ? fallback : value;
    }

    private static String trim(String base) {
        if (base.endsWith("/")) {
            return base.substring(0, base.length() - 1);
        }
        return base;
    }

    private record CacheEntry(String value, long expiresAt) {}
}
