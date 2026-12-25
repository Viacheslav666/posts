package ru.posts.contests;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Evaluates one comment move for the nine interactive contest mechanics. */
public final class ContestEngine {

    private static final Pattern NUMBER = Pattern.compile("-?\\d+");
    private static final Pattern CELL = Pattern.compile("(?i)\\b([a-j])\\s*([1-9]|10)\\b");

    private final Random random;

    public ContestEngine() {
        this(new Random());
    }

    public ContestEngine(Random random) {
        this.random = Objects.requireNonNull(random);
    }

    public ContestOutcome evaluate(String type, Map<String, Object> config, String moveText) {
        String move = moveText == null ? "" : moveText.trim();
        Map<String, Object> cfg = config == null ? Map.of() : config;
        return switch (type == null ? "" : type) {
            case ContestTypes.ROULETTE -> roulette(cfg);
            case ContestTypes.GUESS_NUMBER -> guessNumber(cfg, move);
            case ContestTypes.RPS -> rps(move);
            case ContestTypes.BATTLESHIP -> battleship(cfg, move);
            case ContestTypes.MYSTERY_BOX -> mysteryBox(cfg, move);
            case ContestTypes.SAFE -> safe(cfg, move);
            case ContestTypes.PUZZLE -> puzzle(cfg, move);
            case ContestTypes.FIND_PRIZE -> findPrize(cfg, move);
            case ContestTypes.PREDICTIONS -> predictions(cfg, move);
            default -> ContestOutcome.invalid("Этот тип конкурса не принимает ходы в комментариях.");
        };
    }

    private ContestOutcome roulette(Map<String, Object> cfg) {
        double chance = doubleVal(cfg.get("winChance"), 0.25d);
        chance = Math.max(0d, Math.min(1d, chance));
        boolean won = random.nextDouble() < chance;
        if (won) {
            return ContestOutcome.win(null, "Рулетка остановилась на призе. Поздравляем!");
        }
        return ContestOutcome.lose("Рулетка не выпала на приз. Попробуйте ещё раз, если остались попытки.");
    }

    private ContestOutcome guessNumber(Map<String, Object> cfg, String move) {
        Integer guess = firstInt(move);
        if (guess == null) {
            return ContestOutcome.invalid("Напишите число в комментарии, например: 17");
        }
        int secret = intVal(cfg.get("secret"), 7);
        int min = intVal(cfg.get("min"), 1);
        int max = intVal(cfg.get("max"), 100);
        if (guess < min || guess > max) {
            return ContestOutcome.invalid("Число должно быть от " + min + " до " + max + ".");
        }
        if (guess == secret) {
            return ContestOutcome.win(null, "Верно! Вы угадали число " + secret + ".");
        }
        String hint = guess < secret ? "Загаданное число больше." : "Загаданное число меньше.";
        return ContestOutcome.lose("Не угадали. " + hint);
    }

    private ContestOutcome rps(String move) {
        String player = parseRps(move);
        if (player == null) {
            return ContestOutcome.invalid("Напишите: камень, ножницы или бумага.");
        }
        String[] options = {"камень", "ножницы", "бумага"};
        String bot = options[random.nextInt(options.length)];
        if (player.equals(bot)) {
            return ContestOutcome.lose("Ничья: бот тоже выбрал " + bot + ".");
        }
        boolean win = ("камень".equals(player) && "ножницы".equals(bot))
                || ("ножницы".equals(player) && "бумага".equals(bot))
                || ("бумага".equals(player) && "камень".equals(bot));
        if (win) {
            return ContestOutcome.win(null, "Вы выиграли: " + player + " бьёт " + bot + ".");
        }
        return ContestOutcome.lose("Бот выбрал " + bot + ". В этот раз победа за ботом.");
    }

    private ContestOutcome battleship(Map<String, Object> cfg, String move) {
        String cell = parseCell(move);
        if (cell == null) {
            return ContestOutcome.invalid("Укажите клетку поля, например: B4");
        }
        List<String> prizes = stringList(cfg.get("prizeCells"), List.of("A1"));
        if (containsIgnoreCase(prizes, cell)) {
            return ContestOutcome.win(null, "Попадание! В клетке " + cell.toUpperCase(Locale.ROOT) + " спрятан приз.");
        }
        return ContestOutcome.lose("Мимо. В клетке " + cell.toUpperCase(Locale.ROOT) + " приза нет.");
    }

    private ContestOutcome mysteryBox(Map<String, Object> cfg, String move) {
        Integer box = firstInt(move);
        int boxes = Math.max(1, intVal(cfg.get("boxes"), 5));
        if (box == null || box < 1 || box > boxes) {
            return ContestOutcome.invalid("Напишите номер коробки от 1 до " + boxes + ".");
        }
        List<Integer> prizeBoxes = intList(cfg.get("prizeBoxes"), List.of(1));
        if (prizeBoxes.contains(box)) {
            return ContestOutcome.win(null, "Коробка " + box + " открыта: внутри приз!");
        }
        return ContestOutcome.lose("Коробка " + box + " пустая.");
    }

    private ContestOutcome safe(Map<String, Object> cfg, String move) {
        String code = stringVal(cfg.get("code"), "0000");
        String digits = move.replaceAll("\\D+", "");
        if (digits.isBlank()) {
            return ContestOutcome.invalid("Напишите код сейфа цифрами.");
        }
        if (digits.equals(code)) {
            return ContestOutcome.win(null, "Сейф открыт. Код верный!");
        }
        return ContestOutcome.lose("Код неверный. Сейф остаётся закрытым.");
    }

    private ContestOutcome puzzle(Map<String, Object> cfg, String move) {
        String answer = normalize(stringVal(cfg.get("answer"), "подарок"));
        if (move.isBlank()) {
            return ContestOutcome.invalid("Напишите собранное слово или фразу.");
        }
        if (normalize(move).equals(answer)) {
            return ContestOutcome.win(null, "Пазл собран верно!");
        }
        return ContestOutcome.lose("Пазл пока не сходится. Попробуйте другую комбинацию.");
    }

    private ContestOutcome findPrize(Map<String, Object> cfg, String move) {
        String cell = parseCell(move);
        if (cell == null) {
            Integer n = firstInt(move);
            if (n != null) {
                cell = String.valueOf(n);
            }
        }
        if (cell == null) {
            return ContestOutcome.invalid("Укажите клетку, где по вашему мнению спрятан приз.");
        }
        String prizeCell = stringVal(cfg.get("prizeCell"), "C3");
        if (prizeCell.equalsIgnoreCase(cell) || prizeCell.equals(cell)) {
            return ContestOutcome.win(null, "Вы нашли приз в клетке " + prizeCell + "!");
        }
        return ContestOutcome.lose("В этой клетке приза нет.");
    }

    private ContestOutcome predictions(Map<String, Object> cfg, String move) {
        List<Map<String, Object>> items = mapList(cfg.get("items"));
        if (items.isEmpty()) {
            items = defaultPredictions();
        }
        Map<String, Object> chosen = matchPrediction(items, move);
        if (chosen == null) {
            return ContestOutcome.invalid("Выберите предмет предсказания: напишите его номер или название.");
        }
        String text = stringVal(chosen.get("text"), "Вас ждёт удачный день.");
        boolean prize = boolVal(chosen.get("prize"), false);
        if (prize) {
            return ContestOutcome.win(null, text + " И вам выпал приз!");
        }
        return ContestOutcome.lose(text);
    }

    private static Map<String, Object> matchPrediction(List<Map<String, Object>> items, String move) {
        Integer index = firstInt(move);
        if (index != null && index >= 1 && index <= items.size()) {
            return items.get(index - 1);
        }
        String needle = normalize(move);
        if (needle.isBlank()) {
            return null;
        }
        for (Map<String, Object> item : items) {
            String title = normalize(stringVal(item.get("title"), ""));
            if (!title.isBlank() && (needle.contains(title) || title.contains(needle))) {
                return item;
            }
        }
        return null;
    }

    private static List<Map<String, Object>> defaultPredictions() {
        return List.of(
                Map.of("title", "шар", "text", "Сегодня хороший день для новых начинаний.", "prize", false),
                Map.of("title", "звезда", "text", "Вас ждёт приятный сюрприз.", "prize", true),
                Map.of("title", "ключ", "text", "Откроется важная дверь.", "prize", false));
    }

    static String parseRps(String move) {
        String n = normalize(move);
        if (n.contains("камен") || n.contains("rock") || n.equals("к")) {
            return "камень";
        }
        if (n.contains("ножниц") || n.contains("scissors") || n.equals("н")) {
            return "ножницы";
        }
        if (n.contains("бумаг") || n.contains("paper") || n.equals("б")) {
            return "бумага";
        }
        return null;
    }

    static String parseCell(String move) {
        if (move == null) {
            return null;
        }
        Matcher matcher = CELL.matcher(move);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1).toUpperCase(Locale.ROOT) + matcher.group(2);
    }

    static Integer firstInt(String move) {
        if (move == null) {
            return null;
        }
        Matcher matcher = NUMBER.matcher(move);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Integer.parseInt(matcher.group());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    static int intVal(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    static double doubleVal(Object value, double fallback) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text) {
            try {
                return Double.parseDouble(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    static boolean boolVal(Object value, boolean fallback) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text) {
            return Boolean.parseBoolean(text);
        }
        return fallback;
    }

    static String stringVal(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? fallback : text;
    }

    static List<String> stringList(Object value, List<String> fallback) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            return fallback;
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item != null) {
                out.add(item.toString());
            }
        }
        return out.isEmpty() ? fallback : out;
    }

    static List<Integer> intList(Object value, List<Integer> fallback) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            return fallback;
        }
        List<Integer> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Number number) {
                out.add(number.intValue());
            } else if (item != null) {
                try {
                    out.add(Integer.parseInt(item.toString()));
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        }
        return out.isEmpty() ? fallback : out;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> mapList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                out.add((Map<String, Object>) map);
            }
        }
        return out;
    }

    static boolean containsIgnoreCase(List<String> values, String needle) {
        for (String value : values) {
            if (value != null && value.equalsIgnoreCase(needle)) {
                return true;
            }
        }
        return false;
    }
}
