package ru.posts.cover.resolve;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import ru.posts.cover.model.CoverWidget;
import ru.posts.cover.model.ResolvedWidget;
import ru.posts.cover.ssrf.CoverSafeFetcher;
import ru.posts.cover.ssrf.CoverSsrfBlockedException;
import ru.posts.cover.vk.CoverVkClient;
import ru.posts.cover.vk.CoverVkException;
import ru.posts.cover.vk.CoverVkModels;

/** Resolves live widget values. External HTTP goes through the SSRF-safe fetcher. */
public class CoverWidgetResolver {

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru"));

    private final CoverSafeFetcher fetcher;
    private final CoverVkClient vkClient;
    private final ObjectMapper objectMapper;

    public CoverWidgetResolver(CoverSafeFetcher fetcher, CoverVkClient vkClient, ObjectMapper objectMapper) {
        this.fetcher = fetcher;
        this.vkClient = vkClient;
        this.objectMapper = objectMapper;
    }

    public ResolvedWidget resolve(CoverWidget widget, ResolveContext ctx) {
        String type = widget.type() == null ? "text" : widget.type();
        return switch (type) {
            case "subscriber" -> subscriber(widget, ctx);
            case "datetime" -> datetime(widget, ctx);
            case "weather" -> weather(widget);
            case "currency" -> currency(widget);
            case "text" -> ResolvedWidget.text(widget, widget.prop("text", "Текст"));
            case "group_stats" -> groupStats(widget, ctx);
            case "countdown" -> countdown(widget, ctx);
            case "json_text" -> jsonText(widget);
            case "shape" -> ResolvedWidget.text(widget, "");
            case "icon" -> ResolvedWidget.text(widget, widget.prop("icon", "star"));
            case "image" -> image(widget);
            case "rss_news" -> rss(widget, widget.prop("url", ""), false);
            case "youtube_latest" -> youtube(widget);
            default -> ResolvedWidget.text(widget, widget.prop("text", type));
        };
    }

    private ResolvedWidget subscriber(CoverWidget widget, ResolveContext ctx) {
        if (ctx == null || ctx.accessToken() == null || ctx.groupId() == null || vkClient == null) {
            return ResolvedWidget.text(widget, widget.prop("fallbackName", "Подписчик"));
        }
        try {
            CoverVkModels.SubscriberSnapshot snap = vkClient.latestSubscriber(ctx.groupId(), ctx.accessToken());
            byte[] photo = snap.photoUrl() == null ? null : vkClient.downloadPhoto(snap.photoUrl());
            return new ResolvedWidget(widget, snap.name(), "Подписчик", photo, snap.name());
        } catch (CoverVkException ex) {
            if (ex.rateLimited()) {
                throw ex;
            }
            return ResolvedWidget.text(widget, widget.prop("fallbackName", "Подписчик"));
        } catch (RuntimeException ex) {
            return ResolvedWidget.text(widget, widget.prop("fallbackName", "Подписчик"));
        }
    }

    private ResolvedWidget datetime(CoverWidget widget, ResolveContext ctx) {
        ZoneId zone = ZoneId.of(widget.prop("timezone", ctx == null ? "Europe/Moscow" : ctx.timezone()));
        Instant instant = ctx == null || ctx.now() == null ? Instant.now() : ctx.now();
        String formatted = DATE_TIME.format(ZonedDateTime.ofInstant(instant, zone));
        return ResolvedWidget.text(widget, formatted);
    }

    private ResolvedWidget weather(CoverWidget widget) {
        String city = widget.prop("city", "Москва");
        try {
            String geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name="
                    + URLEncoder.encode(city, StandardCharsets.UTF_8)
                    + "&count=1&language=ru";
            JsonNode geo = objectMapper.readTree(fetcher.fetchText(geoUrl));
            JsonNode first =
                    geo.path("results").isArray() && !geo.path("results").isEmpty()
                            ? geo.path("results").get(0)
                            : null;
            if (first == null) {
                return ResolvedWidget.text(widget, city, "нет данных");
            }
            double lat = first.path("latitude").asDouble();
            double lon = first.path("longitude").asDouble();
            String forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude="
                    + lat
                    + "&longitude="
                    + lon
                    + "&current=temperature_2m,weather_code";
            JsonNode forecast = objectMapper.readTree(fetcher.fetchText(forecastUrl));
            double temp = forecast.path("current").path("temperature_2m").asDouble();
            int code = forecast.path("current").path("weather_code").asInt();
            return ResolvedWidget.text(widget, Math.round(temp) + "°C", city + " · " + weatherLabel(code));
        } catch (Exception ex) {
            return ResolvedWidget.text(widget, city, "погода недоступна");
        }
    }

    private ResolvedWidget currency(CoverWidget widget) {
        try {
            JsonNode root = objectMapper.readTree(fetcher.fetchText("https://www.cbr-xml-daily.ru/daily_json.js"));
            JsonNode valute = root.path("Valute");
            String usd = formatRate(valute.path("USD"));
            String eur = formatRate(valute.path("EUR"));
            String cny = formatRate(valute.path("CNY"));
            return ResolvedWidget.text(widget, "USD " + usd + "  EUR " + eur, "CNY " + cny);
        } catch (Exception ex) {
            return ResolvedWidget.text(widget, "Курс ЦБ", "недоступен");
        }
    }

    private ResolvedWidget groupStats(CoverWidget widget, ResolveContext ctx) {
        if (ctx == null || ctx.accessToken() == null || ctx.groupId() == null || vkClient == null) {
            return ResolvedWidget.text(widget, "Статистика", "нет данных VK");
        }
        try {
            CoverVkModels.GroupStats stats = vkClient.groupStats(ctx.groupId(), ctx.accessToken());
            return ResolvedWidget.text(
                    widget,
                    stats.members() + " участников",
                    stats.posts() + " постов · " + stats.views() + " просмотров");
        } catch (CoverVkException ex) {
            if (ex.rateLimited()) {
                throw ex;
            }
            return ResolvedWidget.text(widget, "Статистика", "нет данных VK");
        } catch (RuntimeException ex) {
            return ResolvedWidget.text(widget, "Статистика", "нет данных VK");
        }
    }

    private ResolvedWidget countdown(CoverWidget widget, ResolveContext ctx) {
        String targetRaw = widget.prop("targetAt", "");
        Instant now = ctx == null || ctx.now() == null ? Instant.now() : ctx.now();
        Instant target;
        try {
            target = Instant.parse(targetRaw);
        } catch (Exception ex) {
            return ResolvedWidget.text(widget, "Обратный отсчёт", "укажите дату");
        }
        Duration left = Duration.between(now, target);
        if (left.isNegative()) {
            return ResolvedWidget.text(widget, "0д 0ч 0м", "событие началось");
        }
        long days = left.toDays();
        long hours = left.minusDays(days).toHours();
        long minutes = left.minusDays(days).minusHours(hours).toMinutes();
        return ResolvedWidget.text(widget, days + "д " + hours + "ч " + minutes + "м", widget.prop("label", ""));
    }

    private ResolvedWidget jsonText(CoverWidget widget) {
        String url = widget.prop("url", "");
        String path = widget.prop("path", "");
        try {
            String body = fetcher.fetchText(url);
            if (path == null || path.isBlank()) {
                return ResolvedWidget.text(widget, trimText(body));
            }
            JsonNode node = objectMapper.readTree(body);
            for (String part : path.split("\\.")) {
                if (part.isBlank()) {
                    continue;
                }
                if (node.isArray()) {
                    node = node.path(Integer.parseInt(part));
                } else {
                    node = node.path(part);
                }
            }
            String value = node.isValueNode() ? node.asText() : node.toString();
            return ResolvedWidget.text(widget, trimText(value));
        } catch (CoverSsrfBlockedException ex) {
            throw ex;
        } catch (Exception ex) {
            return ResolvedWidget.text(widget, "JSON недоступен");
        }
    }

    private ResolvedWidget image(CoverWidget widget) {
        String url = widget.prop("url", "");
        if (url.startsWith("data:image/")) {
            return ResolvedWidget.image(widget, decodeDataUrl(url), null);
        }
        try {
            return ResolvedWidget.image(widget, fetcher.fetchBytes(url), null);
        } catch (Exception ex) {
            return ResolvedWidget.text(widget, "Картинка");
        }
    }

    private ResolvedWidget youtube(CoverWidget widget) {
        String channelId = widget.prop("channelId", "");
        if (channelId.isBlank()) {
            return ResolvedWidget.text(widget, "YouTube", "укажите channel_id");
        }
        String url = "https://www.youtube.com/feeds/videos.xml?channel_id="
                + URLEncoder.encode(channelId, StandardCharsets.UTF_8);
        return rss(widget, url, true);
    }

    private ResolvedWidget rss(CoverWidget widget, String url, boolean youtube) {
        try {
            String xml = fetcher.fetchText(url);
            String title = firstRssTitle(xml);
            return ResolvedWidget.text(widget, title == null ? "Нет новостей" : title, youtube ? "YouTube" : "RSS");
        } catch (CoverSsrfBlockedException ex) {
            throw ex;
        } catch (Exception ex) {
            return ResolvedWidget.text(widget, youtube ? "YouTube недоступен" : "RSS недоступен");
        }
    }

    static String firstRssTitle(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        Document doc = factory.newDocumentBuilder()
                .parse(new java.io.ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        NodeList items = doc.getElementsByTagName("item");
        if (items.getLength() == 0) {
            items = doc.getElementsByTagName("entry");
        }
        if (items.getLength() == 0) {
            return null;
        }
        NodeList titles = ((org.w3c.dom.Element) items.item(0)).getElementsByTagName("title");
        if (titles.getLength() == 0) {
            titles = ((org.w3c.dom.Element) items.item(0)).getElementsByTagNameNS("*", "title");
        }
        return titles.getLength() == 0 ? null : titles.item(0).getTextContent();
    }

    private static String formatRate(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return "н/д";
        }
        return String.format(Locale.US, "%.2f", node.path("Value").asDouble());
    }

    private static String weatherLabel(int code) {
        if (code == 0) {
            return "ясно";
        }
        if (code <= 3) {
            return "облачно";
        }
        if (code <= 67) {
            return "осадки";
        }
        if (code <= 77) {
            return "снег";
        }
        return "погода";
    }

    private static String trimText(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim().replaceAll("\\s+", " ");
        return trimmed.length() > 180 ? trimmed.substring(0, 177) + "..." : trimmed;
    }

    static byte[] decodeDataUrl(String dataUrl) {
        int comma = dataUrl.indexOf(',');
        if (comma < 0) {
            return new byte[0];
        }
        return java.util.Base64.getDecoder().decode(dataUrl.substring(comma + 1));
    }

    public record ResolveContext(String groupId, String accessToken, String timezone, Instant now) {}
}
