package ru.posts.autopub.catalog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AutopubCatalog {

    private AutopubCatalog() {}

    public static List<AutopubModuleInfo> all() {
        List<AutopubModuleInfo> modules = new ArrayList<>();
        modules.add(mod(
                "weather",
                "Погода",
                "Прогноз по городу: короткий текст, подробный текст, карточка или расширенный прогноз на 3 дня.",
                "cloud-sun",
                schema("city", "Москва", "format", "short"),
                "Погода в Москве: +4°, облачно, ветер 3 м/с."));
        modules.add(mod(
                "birthdays",
                "Дни рождения",
                "Поздравление участников сообщества, у которых сегодня день рождения.",
                "cake",
                schema("template", "С днём рождения, {mentions}!", "withCard", false),
                "С днём рождения, [id1|Анна]! Пусть день будет тёплым и спокойным."));
        modules.add(
                mod(
                        "rss",
                        "RSS-лента",
                        "Публикация новых записей из RSS или Atom без повторов.",
                        "rss",
                        schema(
                                "feedUrl",
                                "https://example.com/feed.xml",
                                "template",
                                "{title}\n\n{description}\n{link}"),
                        "Новая статья: как планировать публикации на неделю\n\nКороткий разбор календаря.\nhttps://example.com/plan"));
        modules.add(mod(
                "facts",
                "Факты",
                "Интересный факт из встроенной базы без недавних повторов.",
                "lightbulb",
                schema(),
                "У осьминога три сердца и голубая кровь из-за гемоцианина."));
        modules.add(mod(
                "holidays",
                "Праздники",
                "Список праздников и памятных дат на сегодня.",
                "calendar",
                schema("template", "Сегодня, {date}:\n{holidays}"),
                "Сегодня, 25.12.2026:\n• Католическое Рождество"));
        modules.add(mod(
                "horoscope",
                "Гороскоп",
                "Ежедневный гороскоп для 12 знаков зодиака.",
                "sparkles",
                schema(),
                "Овен: день подходит для коротких решительных шагов.\nТелец: спокойный ритм даст больше, чем рывок."));
        modules.add(
                mod(
                        "movies",
                        "Кино",
                        "Фильм дня из встроенного каталога. Ключ Kinopoisk подключается отдельно, если он задан.",
                        "clapperboard",
                        schema("withPoll", true),
                        "Фильм дня: Брат (1997)\nЖанр: криминал, драма\nРейтинг: 8.3\n\nДембель Данила Багров приезжает в Петербург."));
        modules.add(mod(
                "wisdom",
                "Мудрость",
                "Цитата или мудрое изречение без недавних повторов.",
                "quote",
                schema(),
                "Дорогу осилит идущий."));
        modules.add(mod(
                "questions",
                "Вопросы",
                "Вопрос сообществу и нативный опрос VK.",
                "help-circle",
                schema(),
                "Какой сезон вам ближе всего?"));
        modules.add(mod(
                "memes",
                "Мемы",
                "Свежий пост с картинкой из указанных сообществ-доноров.",
                "smile",
                schema("donorIds", "-1"),
                "Свежий мем из сообщества-донора."));
        modules.add(mod(
                "omens",
                "Приметы",
                "Народная примета из встроенной базы без недавних повторов.",
                "leaf",
                schema(),
                "Если ласточки летают низко, жди дождя."));
        modules.add(mod(
                "stats",
                "Статистика",
                "Сводка сообщества: просмотры, лайки, репосты, комментарии и число участников.",
                "bar-chart",
                schema(
                        "template",
                        "Статистика за {date}: просмотры {views}, лайки {likes}, репосты {reposts}, комментарии {comments}, участники {members}."),
                "Статистика за 25.12.2026: просмотры 1200, лайки 84, репосты 11, комментарии 19, участники 5400."));
        modules.add(mod(
                "random_album_photo",
                "Рандомное фото с альбома",
                "Случайные фото из выбранного альбома VK, от 1 до 10 штук.",
                "image",
                schema("album", "album-1_1", "count", 1, "caption", "Фото дня"),
                "Фото дня"));
        modules.add(mod(
                "json",
                "Json",
                "Публикация текста и вложений из JSON по HTTP(S) адресу.",
                "braces",
                schema("url", "https://example.com/post.json", "textPath", "text", "attachmentsPath", "attachments"),
                "Текст из внешнего JSON."));
        return List.copyOf(modules);
    }

    public static AutopubModuleInfo require(String type) {
        return all().stream()
                .filter(item -> item.type().equals(type))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown module: " + type));
    }

    public static boolean known(String type) {
        return all().stream().anyMatch(item -> item.type().equals(type));
    }

    private static AutopubModuleInfo mod(
            String type, String title, String description, String icon, Map<String, Object> schema, String example) {
        return new AutopubModuleInfo(type, title, description, icon, schema, example, List.of());
    }

    private static Map<String, Object> schema(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
