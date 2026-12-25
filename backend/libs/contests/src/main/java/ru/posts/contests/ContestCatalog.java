package ru.posts.contests;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Static catalog of current, core and themed contest presets. */
public final class ContestCatalog {

    private ContestCatalog() {}

    public static Map<String, Object> snapshot() {
        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("subtitle", "Увеличиваем продажи в группах ВКонтакте с помощью конкурсов.");
        catalog.put("current", current());
        catalog.put("mechanics", mechanics());
        catalog.put("themes", themes());
        return catalog;
    }

    public static List<Map<String, Object>> current() {
        return List.of(
                banner(
                        "winter_roulette",
                        "Зимняя рулетка",
                        "Крутите зимнюю рулетку и ловите призы сезона.",
                        ContestTypes.ROULETTE,
                        "winter_roulette"),
                banner(
                        "new_year_predictions",
                        "Новогодние предсказания",
                        "Выберите предмет и получите новогоднее предсказание или приз.",
                        ContestTypes.PREDICTIONS,
                        "new_year_predictions"),
                banner(
                        "gift_hunt",
                        "Поиск новогодних подарков",
                        "Ищите спрятанные подарки на праздничном поле.",
                        ContestTypes.FIND_PRIZE,
                        "gift_hunt"));
    }

    public static List<Map<String, Object>> mechanics() {
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(mechanic(ContestTypes.ROULETTE, "Рулетка", "Игроки крутят рулетку, шанс выиграть приз."));
        items.add(mechanic(
                ContestTypes.GUESS_NUMBER, "Угадай число", "Кто первым отгадает загаданное число, получает приз."));
        items.add(mechanic(ContestTypes.RPS, "Камень, ножницы, бумага", "Игроки обыгрывают бота."));
        items.add(
                mechanic(ContestTypes.BATTLESHIP, "Морской бой", "Игроки стреляют в ячейки поля, где спрятаны призы."));
        items.add(mechanic(ContestTypes.MYSTERY_BOX, "Коробка с сюрпризом", "Игроки открывают коробки."));
        items.add(mechanic(ContestTypes.SAFE, "Сейф", "Игроки подбирают код к сейфу."));
        items.add(mechanic(ContestTypes.PUZZLE, "Собери пазл", "Игроки собирают пазл."));
        items.add(mechanic(ContestTypes.FIND_PRIZE, "Угадай где приз", "Поиск приза на игровом поле."));
        items.add(mechanic(ContestTypes.PREDICTIONS, "Предсказания", "Выбор предмета с предсказанием или призом."));
        items.add(
                mechanic(
                        ContestTypes.WINNER_PICKER,
                        "Выбрать победителя конкурса VK",
                        "Рандомайзер розыгрыша по ссылке на пост VK: проверка лайка, репоста, комментария, подписки на группу, выбор N победителей с протоколом."));
        return items;
    }

    public static List<Map<String, Object>> themes() {
        return List.of(
                theme(
                        "shooting_range",
                        "Конкурс «Тир»",
                        ContestTypes.BATTLESHIP,
                        "Тир: попадите в цель и заберите приз."),
                theme(
                        "squid_game",
                        "Игра в кальмара",
                        ContestTypes.FIND_PRIZE,
                        "Пройдите поле и найдите спрятанный приз."),
                theme(
                        "family_day",
                        "День любви, семьи и верности",
                        ContestTypes.PREDICTIONS,
                        "Семейные предсказания и тёплые призы."),
                theme("dice", "Кидай кости", ContestTypes.ROULETTE, "Бросок костей решает, кому достанется приз."),
                theme(
                        "spring_predictions",
                        "Предсказания на весну",
                        ContestTypes.PREDICTIONS,
                        "Весенние предсказания для подписчиков."),
                theme(
                        "may_roulette",
                        "Майская рулетка",
                        ContestTypes.ROULETTE,
                        "Майская рулетка с сезонными призами."));
    }

    public static Map<String, Object> defaultConfig(String type, String themePreset) {
        Map<String, Object> config = new LinkedHashMap<>();
        switch (type == null ? "" : type) {
            case ContestTypes.ROULETTE -> config.put("winChance", 0.25d);
            case ContestTypes.GUESS_NUMBER -> {
                config.put("secret", 17);
                config.put("min", 1);
                config.put("max", 50);
            }
            case ContestTypes.RPS -> config.put("bestOf", 1);
            case ContestTypes.BATTLESHIP -> {
                config.put("size", 5);
                config.put("prizeCells", List.of("B2", "D4"));
            }
            case ContestTypes.MYSTERY_BOX -> {
                config.put("boxes", 6);
                config.put("prizeBoxes", List.of(2, 5));
            }
            case ContestTypes.SAFE -> config.put("code", "2580");
            case ContestTypes.PUZZLE -> config.put("answer", "подарок");
            case ContestTypes.FIND_PRIZE -> {
                config.put("size", 5);
                config.put("prizeCell", "C3");
            }
            case ContestTypes.PREDICTIONS -> config.put("items", defaultPredictionItems(themePreset));
            case ContestTypes.WINNER_PICKER -> {
                config.put("requireLike", true);
                config.put("requireRepost", true);
                config.put("requireComment", false);
                config.put("requireMember", true);
                config.put("winnerCount", 1);
            }
            default -> {}
        }
        if (themePreset != null && !themePreset.isBlank()) {
            config.put("themePreset", themePreset);
        }
        return config;
    }

    public static List<Map<String, Object>> defaultPrizes(String themePreset) {
        String title =
                switch (themePreset == null ? "" : themePreset) {
                    case "winter_roulette", "may_roulette" -> "Сезонный приз";
                    case "new_year_predictions", "spring_predictions" -> "Праздничный приз";
                    case "gift_hunt" -> "Новогодний подарок";
                    case "shooting_range" -> "Приз тира";
                    case "squid_game" -> "Приз игры";
                    case "family_day" -> "Семейный приз";
                    case "dice" -> "Приз за удачный бросок";
                    default -> "Приз конкурса";
                };
        Map<String, Object> prize = new LinkedHashMap<>();
        prize.put("title", title);
        prize.put("count", 3);
        prize.put("remaining", 3);
        return List.of(prize);
    }

    private static List<Map<String, Object>> defaultPredictionItems(String themePreset) {
        if ("new_year_predictions".equals(themePreset)) {
            return List.of(
                    item("мандарин", "Год начнётся с тёплых встреч.", false),
                    item("гирлянда", "Вас ждёт яркий праздник и приз.", true),
                    item("свеча", "Загадайте желание: оно ближе, чем кажется.", false));
        }
        if ("spring_predictions".equals(themePreset)) {
            return List.of(
                    item("подснежник", "Весна принесёт лёгкость.", false),
                    item("скворец", "Скоро придёт хорошая новость и приз.", true),
                    item("ручей", "Отпустите лишнее и начните сначала.", false));
        }
        if ("family_day".equals(themePreset)) {
            return List.of(
                    item("ромашка", "Дом наполнится теплом.", false),
                    item("сердце", "Близкие рядом, и вас ждёт приз.", true),
                    item("очаг", "Семейный вечер будет особенно уютным.", false));
        }
        return List.of(
                item("шар", "Сегодня хороший день для новых начинаний.", false),
                item("звезда", "Вас ждёт приятный сюрприз.", true),
                item("ключ", "Откроется важная дверь.", false));
    }

    private static Map<String, Object> banner(
            String id, String title, String description, String mechanic, String themePreset) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        item.put("title", title);
        item.put("description", description);
        item.put("contestType", mechanic);
        item.put("themePreset", themePreset);
        return item;
    }

    private static Map<String, Object> mechanic(String id, String title, String description) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        item.put("title", title);
        item.put("description", description);
        item.put("contestType", id);
        return item;
    }

    private static Map<String, Object> theme(String id, String title, String mechanic, String description) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        item.put("title", title);
        item.put("description", description);
        item.put("contestType", mechanic);
        item.put("themePreset", id);
        item.put("config", defaultConfig(mechanic, id));
        item.put("prizes", defaultPrizes(id));
        return item;
    }

    private static Map<String, Object> item(String title, String text, boolean prize) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", title);
        item.put("text", text);
        item.put("prize", prize);
        return item;
    }
}
