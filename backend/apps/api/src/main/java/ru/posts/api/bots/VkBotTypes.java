package ru.posts.api.bots;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ru.posts.api.web.dto.bots.VkBotDtos;

/** Catalog of the 11 VK community bot types. */
public final class VkBotTypes {

    public static final String FIRST_COMMENT = "first_comment";
    public static final String VK_STORIES = "vk_stories";
    public static final String AI_ASSISTANT = "ai_assistant";
    public static final String COMMENTATOR = "commentator";
    public static final String CHATBOT = "chatbot";
    public static final String ANON_CHAT = "anon_chat";
    public static final String WIKIPEDIA = "wikipedia";
    public static final String WEATHER = "weather_bot";
    public static final String VOICE = "voice_bot";
    public static final String FACT = "fact_bot";
    public static final String MEME = "meme_bot";

    public static final Set<String> ALL = Set.of(
            FIRST_COMMENT,
            VK_STORIES,
            AI_ASSISTANT,
            COMMENTATOR,
            CHATBOT,
            ANON_CHAT,
            WIKIPEDIA,
            WEATHER,
            VOICE,
            FACT,
            MEME);

    public static final Set<String> COMBINABLE = Set.of(WIKIPEDIA, WEATHER, FACT, MEME);

    /** Non-combinable message bots: a community may enable only one of these at a time. */
    public static final Set<String> PRIMARY_MESSAGE = Set.of(CHATBOT, ANON_CHAT, AI_ASSISTANT, VOICE);

    private VkBotTypes() {}

    public static boolean isKnown(String botType) {
        return botType != null && ALL.contains(botType);
    }

    public static boolean isCombinable(String botType) {
        return botType != null && COMBINABLE.contains(botType);
    }

    public static boolean isPrimaryMessageBot(String botType) {
        return botType != null && PRIMARY_MESSAGE.contains(botType) && !isCombinable(botType);
    }

    /**
     * True when enabling {@code botType} would put two primary message bots on the same community.
     * Combinable bots and wall bots never occupy this slot.
     */
    public static boolean conflictsWithEnabledPrimary(String botType, Iterable<String> enabledBotTypes) {
        if (!isPrimaryMessageBot(botType) || enabledBotTypes == null) {
            return false;
        }
        for (String other : enabledBotTypes) {
            if (isPrimaryMessageBot(other) && !botType.equals(other)) {
                return true;
            }
        }
        return false;
    }

    public static String title(String botType) {
        return switch (botType) {
            case FIRST_COMMENT -> "Первокоммент Бот";
            case VK_STORIES -> "VK Истории Бот";
            case AI_ASSISTANT -> "AI Ассистент Бот";
            case COMMENTATOR -> "Комментатор Бот";
            case CHATBOT -> "Чат-бот";
            case ANON_CHAT -> "Анонимный чат";
            case WIKIPEDIA -> "Wikipedia Бот";
            case WEATHER -> "Погода Бот";
            case VOICE -> "Голосовой Бот";
            case FACT -> "Факт Бот";
            case MEME -> "Мем Бот";
            default -> botType;
        };
    }

    public static List<VkBotDtos.VkBotType> catalog() {
        return List.of(
                type(
                        FIRST_COMMENT,
                        "Первокоммент Бот",
                        "Автоматически публикует первый комментарий от имени сообщества под каждым новым постом на стене.",
                        false,
                        false,
                        List.of("wall_post_new"),
                        Map.of("text", "Спасибо, что вы с нами!")),
                type(
                        VK_STORIES,
                        "VK Истории Бот",
                        "Автоматически публикует новые записи сообщества в истории VK.",
                        false,
                        false,
                        List.of("wall_post_new"),
                        Map.of()),
                type(
                        AI_ASSISTANT,
                        "AI Ассистент Бот",
                        "Отвечает в сообщениях и комментариях сообщества с выбранным провайдером, моделью и системным промптом.",
                        false,
                        false,
                        List.of("message_new", "wall_reply_new"),
                        Map.of(
                                "provider",
                                "openai",
                                "model",
                                "gpt-4o-mini",
                                "systemPrompt",
                                "Ты вежливый ассистент сообщества. Отвечай кратко на русском.",
                                "replyInComments",
                                true,
                                "replyInMessages",
                                true)),
                type(
                        COMMENTATOR,
                        "Комментатор Бот",
                        "Автоответы на комментарии стены по ключевым словам.",
                        false,
                        false,
                        List.of("wall_reply_new"),
                        Map.of(
                                "rules",
                                List.of(Map.of(
                                        "keyword",
                                        "цена",
                                        "reply",
                                        "Актуальные цены указаны в описании сообщества.")))),
                type(
                        CHATBOT,
                        "Чат-бот",
                        "Пользовательские команды, ответы и интерактивные кнопки VK.",
                        false,
                        true,
                        List.of("message_new"),
                        Map.of(
                                "commands",
                                List.of(Map.of("command", "привет", "reply", "Здравствуйте! Чем помочь?")),
                                "buttons",
                                List.of("Помощь", "Контакты"))),
                type(
                        ANON_CHAT,
                        "Анонимный чат",
                        "Анонимный чат пользователей через сообщения сообщества: выбор пола, кнопка Начать и команда скрытия клавиатуры.",
                        false,
                        true,
                        List.of("message_new"),
                        Map.of()),
                type(
                        WIKIPEDIA,
                        "Wikipedia Бот",
                        "Команда /wiki ищет краткую справку в русской Википедии. Можно совмещать с другими ботами.",
                        true,
                        false,
                        List.of("message_new"),
                        Map.of()),
                type(
                        WEATHER,
                        "Погода Бот",
                        "Команда /weather показывает погоду в городе. Можно совмещать с другими ботами.",
                        true,
                        true,
                        List.of("message_new"),
                        Map.of("defaultCity", "Москва")),
                type(
                        VOICE,
                        "Голосовой Бот",
                        "Преобразует текстовые сообщения в голосовые через VK audio_message.",
                        false,
                        false,
                        List.of("message_new"),
                        Map.of("ttsProvider", "free")),
                type(
                        FACT,
                        "Факт Бот",
                        "Команда /fact возвращает случайный факт из встроенной базы. Можно совмещать с другими ботами.",
                        true,
                        true,
                        List.of("message_new"),
                        Map.of()),
                type(
                        MEME,
                        "Мем Бот",
                        "Кнопка «Хочу мем» присылает случайный мем из сообществ-доноров. Можно совмещать с другими ботами.",
                        true,
                        true,
                        List.of("message_new"),
                        Map.of("donorGroupIds", List.of())));
    }

    public static Map<String, Object> defaultConfig(String botType) {
        return catalog().stream()
                .filter(item -> item.id().equals(botType))
                .findFirst()
                .map(VkBotDtos.VkBotType::defaultConfig)
                .orElseGet(Map::of);
    }

    private static VkBotDtos.VkBotType type(
            String id,
            String title,
            String description,
            boolean combinable,
            boolean keyboardBadge,
            List<String> eventTypes,
            Map<String, Object> defaultConfig) {
        return new VkBotDtos.VkBotType(
                id, title, description, combinable, keyboardBadge, eventTypes, new LinkedHashMap<>(defaultConfig));
    }
}
