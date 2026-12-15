package ru.posts.grabber.fetch;

/** Per-source outcome of one grabber scan. Reasons are Russian UI copy. */
public final class GrabberSourceStatus {

    public static final String OK = "ok";
    public static final String NO_NEW = "no_new";
    public static final String NOT_CHECKED = "not_checked";
    public static final String KEY_INVALID = "key_invalid";
    public static final String WALL_UNAVAILABLE = "wall_unavailable";
    public static final String RATE_LIMITED = "rate_limited";
    public static final String MALFORMED = "malformed";
    public static final String LAGGING = "lagging";
    public static final String TRANSIENT = "transient";
    public static final String ANCHORED = "anchored";

    public static final String TOKEN_MISSING_REASON = "Ключ чтения VK не настроен";
    public static final String ANCHOR_SAVED_REASON = "Начальная точка сохранена";

    private GrabberSourceStatus() {}

    public static String reason(String status) {
        if (status == null) {
            return "Источник не проверен";
        }
        return switch (status) {
            case OK -> "Проверен";
            case NO_NEW -> "Новых постов нет";
            case NOT_CHECKED -> "Источник не проверен";
            case KEY_INVALID -> "Ключ VK недействителен";
            case WALL_UNAVAILABLE -> "Стена недоступна";
            case RATE_LIMITED -> "VK ограничил частоту запросов";
            case MALFORMED -> "VK вернул некорректный ответ";
            case LAGGING -> "Проверка не успела догнать стену";
            case TRANSIENT -> "VK временно недоступен";
            case ANCHORED -> ANCHOR_SAVED_REASON;
            default -> "Источник не проверен";
        };
    }

    /** A source that did not finish cleanly. Lagging is not a hard failure, but it is not success. */
    public static boolean unfinished(String status) {
        return LAGGING.equals(status)
                || KEY_INVALID.equals(status)
                || WALL_UNAVAILABLE.equals(status)
                || RATE_LIMITED.equals(status)
                || MALFORMED.equals(status)
                || TRANSIENT.equals(status)
                || NOT_CHECKED.equals(status);
    }

    public static boolean hardFailure(String status) {
        return KEY_INVALID.equals(status)
                || WALL_UNAVAILABLE.equals(status)
                || RATE_LIMITED.equals(status)
                || MALFORMED.equals(status)
                || TRANSIENT.equals(status);
    }
}
