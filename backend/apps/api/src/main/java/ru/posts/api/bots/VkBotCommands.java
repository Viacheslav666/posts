package ru.posts.api.bots;

import java.util.Locale;
import java.util.Optional;

/** Parsers for combinable slash-commands and keyboard labels. */
public final class VkBotCommands {

    private VkBotCommands() {}

    public static Optional<String> wikiQuery(String text) {
        return argument(text, "wiki");
    }

    public static Optional<String> weatherCity(String text) {
        Optional<String> argument = argument(text, "weather");
        if (argument.isPresent()) {
            return argument;
        }
        if (equalsLabel(text, "погода") || equalsLabel(text, "weather")) {
            return Optional.of("");
        }
        return Optional.empty();
    }

    public static boolean isFact(String text) {
        return startsCommand(text, "fact") || equalsLabel(text, "факт") || equalsLabel(text, "случайный факт");
    }

    public static boolean isMeme(String text) {
        return equalsLabel(text, "хочу мем")
                || equalsLabel(text, "мем")
                || startsCommand(text, "meme")
                || startsCommand(text, "мем");
    }

    public static boolean isAnonStart(String text) {
        return equalsLabel(text, "начать") || equalsLabel(text, "start");
    }

    public static boolean isAnonStopKeyboard(String text) {
        return equalsLabel(text, "!кнопкистоп") || equalsLabel(text, "кнопкистоп");
    }

    public static boolean isAnonStopChat(String text) {
        return equalsLabel(text, "стоп") || equalsLabel(text, "закончить") || equalsLabel(text, "/stop");
    }

    public static Optional<String> genderChoice(String text) {
        if (equalsLabel(text, "я парень") || equalsLabel(text, "парень") || equalsLabel(text, "мужской")) {
            return Optional.of("male");
        }
        if (equalsLabel(text, "я девушка") || equalsLabel(text, "девушка") || equalsLabel(text, "женский")) {
            return Optional.of("female");
        }
        return Optional.empty();
    }

    public static Optional<String> preferredGenderChoice(String text) {
        if (equalsLabel(text, "ищу парня") || equalsLabel(text, "парня")) {
            return Optional.of("male");
        }
        if (equalsLabel(text, "ищу девушку") || equalsLabel(text, "девушку")) {
            return Optional.of("female");
        }
        if (equalsLabel(text, "любой пол") || equalsLabel(text, "все равно") || equalsLabel(text, "всё равно")) {
            return Optional.of("any");
        }
        return Optional.empty();
    }

    static Optional<String> argument(String text, String command) {
        if (text == null) {
            return Optional.empty();
        }
        String trimmed = text.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        String slash = "/" + command;
        if (lower.equals(slash) || lower.equals(command)) {
            return Optional.of("");
        }
        if (lower.startsWith(slash + " ")) {
            return Optional.of(trimmed.substring(slash.length()).trim());
        }
        if (lower.startsWith(command + " ")) {
            return Optional.of(trimmed.substring(command.length()).trim());
        }
        return Optional.empty();
    }

    static boolean startsCommand(String text, String command) {
        return argument(text, command).isPresent();
    }

    static boolean equalsLabel(String text, String label) {
        if (text == null || label == null) {
            return false;
        }
        return VkBotKeywordMatcher.normalize(text).equals(VkBotKeywordMatcher.normalize(label));
    }
}
