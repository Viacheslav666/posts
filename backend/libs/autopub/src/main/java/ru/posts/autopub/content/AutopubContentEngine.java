package ru.posts.autopub.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import ru.posts.autopub.AutopubProperties;
import ru.posts.autopub.http.AutopubHttpClient;
import ru.posts.autopub.schedule.AutopubSchedule;
import ru.posts.autopub.ssrf.AutopubSsrfGuard;
import ru.posts.autopub.vk.AutopubVkClient;

public class AutopubContentEngine {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final List<String> FACTS = AutopubResources.strings("facts.json");
    private static final List<String> WISDOM = AutopubResources.strings("wisdom.json");
    private static final List<String> OMENS = AutopubResources.strings("omens.json");
    private static final List<Map<String, Object>> QUESTIONS = AutopubResources.maps("questions.json");
    private static final List<Map<String, Object>> MOVIES = AutopubResources.maps("movies.json");
    private static final Map<String, Object> HOLIDAYS = AutopubResources.map("holidays.json");
    private static final Map<String, Object> HOROSCOPE_FALLBACK = AutopubResources.map("horoscope-fallback.json");
    private static final String[] SIGNS = {
        "aries", "taurus", "gemini", "cancer", "leo", "virgo",
        "libra", "scorpio", "sagittarius", "capricorn", "aquarius", "pisces"
    };
    private static final String[] SIGN_RU = {
        "Овен", "Телец", "Близнецы", "Рак", "Лев", "Дева",
        "Весы", "Скорпион", "Стрелец", "Козерог", "Водолей", "Рыбы"
    };

    private final AutopubProperties properties;
    private final AutopubHttpClient http;
    private final AutopubVkClient vk;
    private final ObjectMapper mapper;

    public AutopubContentEngine(
            AutopubProperties properties, AutopubHttpClient http, AutopubVkClient vk, ObjectMapper mapper) {
        this.properties = properties;
        this.http = http;
        this.vk = vk;
        this.mapper = mapper;
    }

    public AutopubDraft generate(
            String moduleType,
            Map<String, Object> config,
            Collection<String> usedKeys,
            String timezone,
            Instant now,
            String vkToken,
            String groupExternalId,
            boolean preview) {
        Map<String, Object> cfg = config == null ? Map.of() : config;
        Collection<String> used = usedKeys == null ? List.of() : usedKeys;
        Instant clock = now == null ? Instant.now() : now;
        LocalDate today = AutopubSchedule.today(timezone, clock);
        return switch (moduleType) {
            case "weather" -> weather(cfg, today, preview);
            case "birthdays" -> birthdays(cfg, today, vkToken, groupExternalId, preview);
            case "rss" -> rss(cfg, used, preview);
            case "facts" -> pickText("fact", FACTS, used);
            case "holidays" -> holidays(cfg, today);
            case "horoscope" -> horoscope(today, preview);
            case "movies" -> movies(cfg, used, preview);
            case "wisdom" -> pickText("wisdom", WISDOM, used);
            case "questions" -> questions(used);
            case "memes" -> memes(cfg, used, vkToken, preview);
            case "omens" -> pickText("omen", OMENS, used);
            case "stats" -> stats(cfg, today, vkToken, groupExternalId, preview);
            case "random_album_photo" -> album(cfg, used, vkToken, preview);
            case "json" -> json(cfg, used, preview);
            default -> throw new IllegalArgumentException("Unknown module: " + moduleType);
        };
    }

    private AutopubDraft weather(Map<String, Object> cfg, LocalDate today, boolean preview) {
        String city = AutopubPick.str(cfg, "city", "Москва");
        String format = AutopubPick.str(cfg, "format", "short");
        WeatherSnapshot snap = preview ? WeatherSnapshot.sample(city) : fetchWeather(city);
        String text =
                switch (format) {
                    case "detailed" -> snap.detailed();
                    case "card" -> snap.card();
                    case "extended" -> snap.extended();
                    default -> snap.shortText();
                };
        return AutopubDraft.of(text, "weather:" + city.toLowerCase(Locale.ROOT) + ":" + today + ":" + format);
    }

    private WeatherSnapshot fetchWeather(String city) {
        try {
            String geoUrl = properties.getWeatherGeocodeUrl()
                    + "/v1/search?name="
                    + java.net.URLEncoder.encode(city, java.nio.charset.StandardCharsets.UTF_8)
                    + "&count=1&language=ru&format=json";
            JsonNode geo = mapper.readTree(http.getTrusted(geoUrl));
            JsonNode first = geo.path("results").path(0);
            if (first.isMissingNode()) {
                return WeatherSnapshot.sample(city);
            }
            double lat = first.path("latitude").asDouble();
            double lon = first.path("longitude").asDouble();
            String resolved = first.path("name").asText(city);
            String forecastUrl = properties.getWeatherBaseUrl()
                    + "/v1/forecast?latitude="
                    + lat
                    + "&longitude="
                    + lon
                    + "&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code"
                    + "&daily=temperature_2m_max,temperature_2m_min,weather_code&forecast_days=3&timezone=auto";
            JsonNode forecast = mapper.readTree(http.getTrusted(forecastUrl));
            return WeatherSnapshot.fromApi(resolved, forecast);
        } catch (Exception ex) {
            return WeatherSnapshot.sample(city);
        }
    }

    private AutopubDraft birthdays(
            Map<String, Object> cfg, LocalDate today, String token, String groupId, boolean preview) {
        String template = AutopubPick.str(cfg, "template", "С днём рождения, {mentions}!");
        if (preview || token == null || groupId == null) {
            String mentions = "[id1|Анна], [id2|Иван]";
            return AutopubDraft.of(template.replace("{mentions}", mentions), "birthdays:" + today);
        }
        List<Map<String, Object>> members = vk.groupMembersWithBirthdays(token, groupId.replace("-", ""), 10);
        List<String> mentions = new ArrayList<>();
        String needle = String.format("%d.%d", today.getDayOfMonth(), today.getMonthValue());
        String needlePad = String.format("%02d.%02d", today.getDayOfMonth(), today.getMonthValue());
        for (Map<String, Object> member : members) {
            String bdate = String.valueOf(member.getOrDefault("bdate", ""));
            if (bdate.startsWith(needle) || bdate.startsWith(needlePad) || matchesDayMonth(bdate, today)) {
                long id = ((Number) member.get("id")).longValue();
                String name = (member.get("first_name") + " " + member.get("last_name")).trim();
                mentions.add("[id" + id + "|" + name + "]");
            }
        }
        if (mentions.isEmpty()) {
            return AutopubDraft.skip("Сегодня нет именинников");
        }
        return AutopubDraft.of(template.replace("{mentions}", String.join(", ", mentions)), "birthdays:" + today);
    }

    private static boolean matchesDayMonth(String bdate, LocalDate today) {
        String[] parts = bdate.split("\\.");
        if (parts.length < 2) {
            return false;
        }
        try {
            return Integer.parseInt(parts[0]) == today.getDayOfMonth()
                    && Integer.parseInt(parts[1]) == today.getMonthValue();
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private AutopubDraft rss(Map<String, Object> cfg, Collection<String> used, boolean preview) {
        String template = AutopubPick.str(cfg, "template", "{title}\n\n{description}\n{link}");
        if (preview) {
            return AutopubDraft.of(
                    template.replace("{title}", "Как планировать публикации")
                            .replace("{description}", "Короткий разбор календаря на неделю.")
                            .replace("{link}", "https://example.com/plan"),
                    "rss:preview");
        }
        String feedUrl = AutopubPick.str(cfg, "feedUrl", "");
        AutopubSsrfGuard.validateHttpUrl(feedUrl, properties.getAllowedHosts());
        String xml = http.get(feedUrl);
        List<RssItem> items = RssParser.parse(xml);
        for (RssItem item : items) {
            String key = "rss:" + item.key();
            if (!used.contains(key)) {
                String text = template.replace("{title}", item.title())
                        .replace("{description}", item.description())
                        .replace("{link}", item.link());
                return AutopubDraft.of(text, key);
            }
        }
        return AutopubDraft.skip("Новых записей в ленте нет");
    }

    private AutopubDraft pickText(String prefix, List<String> catalog, Collection<String> used) {
        String value = AutopubPick.unused(catalog, used, item -> prefix + ":" + item.hashCode());
        return AutopubDraft.of(value, prefix + ":" + value.hashCode());
    }

    private AutopubDraft holidays(Map<String, Object> cfg, LocalDate today) {
        String key = String.format("%02d-%02d", today.getMonthValue(), today.getDayOfMonth());
        Object raw = HOLIDAYS.get(key);
        List<String> titles = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                titles.add(String.valueOf(item));
            }
        }
        if (titles.isEmpty()) {
            titles.add("Памятный день календаря");
        }
        StringBuilder list = new StringBuilder();
        for (String title : titles) {
            list.append("• ").append(title).append('\n');
        }
        String template = AutopubPick.str(cfg, "template", "Сегодня, {date}:\n{holidays}");
        String text = template.replace("{date}", today.format(DATE))
                .replace("{holidays}", list.toString().trim());
        return AutopubDraft.of(text, "holidays:" + today);
    }

    private AutopubDraft horoscope(LocalDate today, boolean preview) {
        Map<String, String> texts = new LinkedHashMap<>();
        if (!preview) {
            try {
                String xml = http.getTrusted(properties.getHoroscopeUrl());
                texts.putAll(HoroscopeParser.parse(xml));
            } catch (Exception ignored) {
                texts.clear();
            }
        }
        StringBuilder out =
                new StringBuilder("Гороскоп на ").append(today.format(DATE)).append('\n');
        for (int i = 0; i < SIGNS.length; i++) {
            String body = texts.getOrDefault(SIGNS[i], String.valueOf(HOROSCOPE_FALLBACK.get(SIGNS[i])));
            if (!body.startsWith(SIGN_RU[i])) {
                out.append(SIGN_RU[i]).append(": ");
            }
            out.append(body).append('\n');
        }
        return AutopubDraft.of(out.toString().trim(), "horoscope:" + today);
    }

    private AutopubDraft movies(Map<String, Object> cfg, Collection<String> used, boolean preview) {
        Map<String, Object> movie = null;
        if (!preview
                && properties.getKinopoiskApiKey() != null
                && !properties.getKinopoiskApiKey().isBlank()) {
            movie = fetchKinopoisk();
        }
        if (movie == null) {
            movie = AutopubPick.unused(MOVIES, used, item -> "movie:" + item.get("title"));
        }
        String title = String.valueOf(movie.getOrDefault("title", "Фильм"));
        String text = "Фильм дня: "
                + title
                + " ("
                + movie.getOrDefault("year", "")
                + ")\nЖанр: "
                + movie.getOrDefault("genre", "")
                + "\nРейтинг: "
                + movie.getOrDefault("rating", "")
                + "\n\n"
                + movie.getOrDefault("description", "");
        Map<String, Object> poll = null;
        if (AutopubPick.bool(cfg, "withPoll", true)) {
            poll = Map.of("question", "Смотрели этот фильм?", "answers", List.of("Да", "Нет", "Хочу посмотреть"));
        }
        return new AutopubDraft(text, List.of(), poll, "movie:" + title, false);
    }

    private Map<String, Object> fetchKinopoisk() {
        try {
            String url = properties.getKinopoiskBaseUrl() + "/api/v2.2/films/collections?type=TOP_250_MOVIES&page=1";
            java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
            java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url))
                    .header("X-API-KEY", properties.getKinopoiskApiKey())
                    .GET()
                    .build();
            java.net.http.HttpResponse<String> response =
                    client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                return null;
            }
            JsonNode items = mapper.readTree(response.body()).path("items");
            if (!items.isArray() || items.isEmpty()) {
                return null;
            }
            JsonNode item =
                    items.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(items.size()));
            Map<String, Object> movie = new LinkedHashMap<>();
            movie.put("title", item.path("nameRu").asText(item.path("nameEn").asText("Фильм")));
            movie.put("year", item.path("year").asText(""));
            movie.put("genre", item.path("genres").path(0).path("genre").asText(""));
            movie.put("rating", item.path("ratingKinopoisk").asText(""));
            movie.put(
                    "description",
                    item.path("shortDescription")
                            .asText(item.path("description").asText("")));
            return movie;
        } catch (Exception ex) {
            return null;
        }
    }

    private AutopubDraft questions(Collection<String> used) {
        Map<String, Object> question = AutopubPick.unused(
                QUESTIONS,
                used,
                item -> "question:" + String.valueOf(item.get("text")).hashCode());
        String text = String.valueOf(question.get("text"));
        @SuppressWarnings("unchecked")
        List<String> answers = question.get("answers") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of("Да", "Нет");
        Map<String, Object> poll = Map.of("question", text, "answers", answers);
        return new AutopubDraft(text, List.of(), poll, "question:" + text.hashCode(), false);
    }

    private AutopubDraft memes(Map<String, Object> cfg, Collection<String> used, String token, boolean preview) {
        if (preview || token == null) {
            return new AutopubDraft("Свежий мем из сообщества-донора.", List.of(), null, "meme:preview", false);
        }
        String donors = AutopubPick.str(cfg, "donorIds", "");
        if (donors.isBlank()) {
            return AutopubDraft.skip("Не указаны сообщества-доноры");
        }
        for (String donor : donors.split("[,\\s]+")) {
            if (donor.isBlank()) {
                continue;
            }
            String owner = donor.startsWith("-")
                    ? donor
                    : "-" + donor.replace("club", "").replace("public", "");
            List<Map<String, Object>> posts = vk.wallPosts(token, owner, 20);
            for (Map<String, Object> post : posts) {
                @SuppressWarnings("unchecked")
                List<String> photos = post.get("photos") instanceof List<?> list
                        ? list.stream().map(String::valueOf).toList()
                        : List.of();
                if (photos.isEmpty()) {
                    continue;
                }
                String key = "meme:" + post.get("owner_id") + "_" + post.get("id");
                if (used.contains(key)) {
                    continue;
                }
                String text = String.valueOf(post.getOrDefault("text", "")).trim();
                if (text.isBlank()) {
                    text = "Мем дня";
                }
                return new AutopubDraft(text, photos, null, key, false);
            }
        }
        return AutopubDraft.skip("Свежих мемов не нашлось");
    }

    private AutopubDraft stats(
            Map<String, Object> cfg, LocalDate today, String token, String groupId, boolean preview) {
        Map<String, Integer> values = new LinkedHashMap<>();
        if (preview || token == null || groupId == null) {
            values.put("views", 1200);
            values.put("likes", 84);
            values.put("reposts", 11);
            values.put("comments", 19);
            values.put("members", 5400);
        } else {
            values.putAll(vk.communityStats(token, groupId.replace("-", "")));
        }
        String template = AutopubPick.str(
                cfg,
                "template",
                "Статистика за {date}: просмотры {views}, лайки {likes}, репосты {reposts}, комментарии {comments}, участники {members}.");
        String text = template.replace("{date}", today.format(DATE))
                .replace("{views}", String.valueOf(values.getOrDefault("views", 0)))
                .replace("{likes}", String.valueOf(values.getOrDefault("likes", 0)))
                .replace("{reposts}", String.valueOf(values.getOrDefault("reposts", 0)))
                .replace("{comments}", String.valueOf(values.getOrDefault("comments", 0)))
                .replace("{members}", String.valueOf(values.getOrDefault("members", 0)));
        return AutopubDraft.of(text, "stats:" + today);
    }

    private AutopubDraft album(Map<String, Object> cfg, Collection<String> used, String token, boolean preview) {
        int count = Math.max(1, Math.min(10, AutopubPick.integer(cfg, "count", 1)));
        String caption = AutopubPick.str(cfg, "caption", "Фото дня");
        if (preview || token == null) {
            return new AutopubDraft(caption, List.of("photo-1_1"), null, "album:preview", false);
        }
        AlbumRef album = AlbumRef.parse(AutopubPick.str(cfg, "album", ""));
        List<String> photos = vk.albumPhotos(token, album.ownerId(), album.albumId(), 200);
        List<String> picked = new ArrayList<>();
        List<String> pool = new ArrayList<>(photos);
        java.util.Collections.shuffle(pool);
        for (String photo : pool) {
            if (used.contains("photo:" + photo)) {
                continue;
            }
            picked.add(photo);
            if (picked.size() >= count) {
                break;
            }
        }
        if (picked.isEmpty()) {
            return AutopubDraft.skip("В альбоме нет новых фото");
        }
        return new AutopubDraft(caption, picked, null, "photo:" + picked.get(0), false);
    }

    private AutopubDraft json(Map<String, Object> cfg, Collection<String> used, boolean preview) {
        if (preview) {
            return AutopubDraft.of("Текст из внешнего JSON.", "json:preview");
        }
        String url = AutopubPick.str(cfg, "url", "");
        AutopubSsrfGuard.validateHttpUrl(url, properties.getAllowedHosts());
        try {
            JsonNode root = mapper.readTree(http.get(url));
            String textPath = AutopubPick.str(cfg, "textPath", "text");
            String attachmentsPath = AutopubPick.str(cfg, "attachmentsPath", "attachments");
            String text = pathText(root, textPath);
            List<String> attachments = pathList(root, attachmentsPath);
            String key = "json:" + Integer.toHexString((url + "|" + text).hashCode());
            if (used.contains(key)) {
                return AutopubDraft.skip("Этот JSON уже публиковали");
            }
            return new AutopubDraft(text, attachments, null, key, false);
        } catch (Exception ex) {
            throw new IllegalStateException("Не удалось прочитать JSON: " + ex.getMessage(), ex);
        }
    }

    private static String pathText(JsonNode root, String path) {
        JsonNode node = walk(root, path);
        return node == null || node.isMissingNode() ? "" : node.asText("");
    }

    private static List<String> pathList(JsonNode root, String path) {
        JsonNode node = walk(root, path);
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                out.add(item.asText());
            }
        }
        return out;
    }

    private static JsonNode walk(JsonNode root, String path) {
        JsonNode node = root;
        for (String part : path.split("\\.")) {
            if (node == null) {
                return null;
            }
            node = node.path(part);
        }
        return node;
    }

    record RssItem(String key, String title, String description, String link) {}

    static final class RssParser {
        private static final Pattern ITEM = Pattern.compile("<(item|entry)[\\s\\S]*?</\\1>", Pattern.CASE_INSENSITIVE);

        static List<RssItem> parse(String xml) {
            List<RssItem> items = new ArrayList<>();
            Matcher matcher = ITEM.matcher(xml == null ? "" : xml);
            while (matcher.find()) {
                String block = matcher.group();
                String title = tag(block, "title");
                String link = tag(block, "link");
                if (link.isBlank()) {
                    Matcher href = Pattern.compile("href=[\"']([^\"']+)[\"']").matcher(block);
                    if (href.find()) {
                        link = href.group(1);
                    }
                }
                String description = tag(block, "description");
                if (description.isBlank()) {
                    description = tag(block, "summary");
                }
                String guid = tag(block, "guid");
                if (guid.isBlank()) {
                    guid = tag(block, "id");
                }
                String key = !guid.isBlank() ? guid : link;
                if (!key.isBlank()) {
                    items.add(new RssItem(key, title, strip(description), link));
                }
            }
            return items;
        }

        private static String tag(String block, String name) {
            Matcher matcher = Pattern.compile(
                            "<" + name + "[^>]*>([\\s\\S]*?)</" + name + ">", Pattern.CASE_INSENSITIVE)
                    .matcher(block);
            return matcher.find() ? strip(matcher.group(1)) : "";
        }

        private static String strip(String value) {
            return value.replace("<![CDATA[", "")
                    .replace("]]>", "")
                    .replaceAll("<[^>]+>", "")
                    .trim();
        }
    }

    static final class HoroscopeParser {
        static Map<String, String> parse(String xml) {
            Map<String, String> out = new LinkedHashMap<>();
            if (xml == null) {
                return out;
            }
            for (String sign : SIGNS) {
                Matcher matcher = Pattern.compile(
                                "<" + sign + ">[\\s\\S]*?<today>([\\s\\S]*?)</today>", Pattern.CASE_INSENSITIVE)
                        .matcher(xml);
                if (matcher.find()) {
                    out.put(sign, matcher.group(1).replaceAll("<[^>]+>", "").trim());
                }
            }
            return out;
        }
    }

    record AlbumRef(String ownerId, String albumId) {
        static AlbumRef parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("Не указан альбом");
            }
            Matcher album = Pattern.compile("album(-?\\d+)_(\\d+)").matcher(raw);
            if (album.find()) {
                return new AlbumRef(album.group(1), album.group(2));
            }
            Matcher pair = Pattern.compile("(-?\\d+)[_:](\\d+)").matcher(raw);
            if (pair.find()) {
                return new AlbumRef(pair.group(1), pair.group(2));
            }
            throw new IllegalArgumentException("Не удалось разобрать альбом");
        }
    }

    record WeatherSnapshot(String city, double temp, String condition, int humidity, double wind, List<String> days) {
        static WeatherSnapshot sample(String city) {
            return new WeatherSnapshot(city, 4, "облачно", 72, 3.2, List.of("завтра +3°", "послезавтра +2°"));
        }

        static WeatherSnapshot fromApi(String city, JsonNode forecast) {
            JsonNode current = forecast.path("current");
            double temp = current.path("temperature_2m").asDouble(0);
            int humidity = current.path("relative_humidity_2m").asInt(0);
            double wind = current.path("wind_speed_10m").asDouble(0);
            String condition = weatherLabel(current.path("weather_code").asInt(3));
            List<String> days = new ArrayList<>();
            JsonNode daily = forecast.path("daily");
            for (int i = 0; i < daily.path("time").size() && i < 3; i++) {
                days.add(daily.path("time").path(i).asText()
                        + ": "
                        + daily.path("temperature_2m_min").path(i).asInt()
                        + "…"
                        + daily.path("temperature_2m_max").path(i).asInt()
                        + "°, "
                        + weatherLabel(daily.path("weather_code").path(i).asInt()));
            }
            return new WeatherSnapshot(city, temp, condition, humidity, wind, days);
        }

        String shortText() {
            return "Погода в " + city + ": " + signed(temp) + ", " + condition + ", ветер " + wind + " м/с.";
        }

        String detailed() {
            return shortText() + " Влажность " + humidity + "%.";
        }

        String card() {
            return "┌ " + city + "\n│ " + signed(temp) + "  " + condition + "\n│ влажность " + humidity + "%\n│ ветер "
                    + wind + " м/с\n└";
        }

        String extended() {
            StringBuilder out = new StringBuilder(detailed()).append("\nПрогноз на 3 дня:");
            for (String day : days) {
                out.append("\n• ").append(day);
            }
            return out.toString();
        }

        private static String signed(double temp) {
            int value = (int) Math.round(temp);
            return (value > 0 ? "+" : "") + value + "°";
        }

        private static String weatherLabel(int code) {
            if (code == 0) {
                return "ясно";
            }
            if (code <= 3) {
                return "облачно";
            }
            if (code <= 67) {
                return "дождь";
            }
            if (code <= 77) {
                return "снег";
            }
            return "переменная облачность";
        }
    }
}
