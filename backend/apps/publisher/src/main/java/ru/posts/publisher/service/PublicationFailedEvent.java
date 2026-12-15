package ru.posts.publisher.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import ru.posts.social.vk.VkWallPostGate;

/** Payload and Russian copy for {@code publication.failed}. */
public final class PublicationFailedEvent {

    private PublicationFailedEvent() {}

    public static String russianMessage(String network, String errorCode, String raw) {
        if (raw != null && raw.contains("VK не разрешает публикацию")) {
            return VkWallPostGate.BLOCK_MESSAGE;
        }
        if ("no_permissions".equals(errorCode) || VkWallPostGate.PROFILE_TYPE_ERROR.equals(errorCode)) {
            if ("vk".equals(network)) {
                return VkWallPostGate.BLOCK_MESSAGE;
            }
            return "Недостаточно прав для публикации. Переподключите канал.";
        }
        String code = errorCode == null ? "" : errorCode;
        if (code.startsWith("missing_scope:")) {
            String scope = code.substring("missing_scope:".length());
            return switch (scope) {
                case "photos" -> "Фото недоступны: у токена нет права photos. Опубликуйте текст или переподключите канал после обновления прав.";
                case "video" -> "Видео недоступно: у токена нет права video. Опубликуйте текст или переподключите канал после обновления прав.";
                case "docs" -> "Документ недоступен: у токена нет права docs. Опубликуйте текст или переподключите канал после обновления прав.";
                case "wall" -> "Публикация на стену недоступна: у токена нет права wall.";
                case "stories" -> "Истории недоступны: у токена нет права stories.";
                default -> "Не хватает права " + scope + ".";
            };
        }
        if (code.startsWith("vk_denied:")) {
            return "ВКонтакте отклонил запрос. Повторное подключение не поможет.";
        }
        if ("channel_access".equals(code) || code.startsWith("channel_access")) {
            return "Нет доступа к этому сообществу. Проверьте, что вы администратор.";
        }
        if ("vk_clips_unavailable".equals(code)) {
            return "Клипы недоступны для этого приложения.";
        }
        if ("vk_birthdays_forbidden".equals(code) || code.contains("groups.getMembers")) {
            return "Список участников недоступен для этого сообщества.";
        }
        return switch (code) {
            case "auth" -> "Канал нужно переподключить: доступ отклонён.";
            case "attempts_exhausted" -> "Не удалось опубликовать после нескольких попыток.";
            case "permanent" -> "Публикация отклонена и не будет повторена.";
            case "rate_limited" -> "ВКонтакте ограничил частоту запросов. Повторим позже.";
            default -> "Не удалось опубликовать пост.";
        };
    }

    /** Short next step shown next to a failed publication. */
    public static String recommendation(String errorCode) {
        String code = errorCode == null ? "" : errorCode;
        if (code.startsWith("missing_scope:photos")) {
            return "Опубликуйте текст без фото или переподключите канал, когда право photos будет включено.";
        }
        if (code.startsWith("missing_scope:")) {
            return "Переподключите канал после обновления прав или уберите вложение.";
        }
        if (code.startsWith("vk_denied:") || "vk_clips_unavailable".equals(code)) {
            return "Исправьте содержимое поста. Повторный вход в ВК не нужен.";
        }
        if ("channel_access".equals(code)) {
            return "Проверьте права администратора сообщества.";
        }
        if ("auth".equals(code)) {
            return "Переподключите канал.";
        }
        if ("rate_limited".equals(code)) {
            return "Подождите и повторите публикацию.";
        }
        return null;
    }

    public static String payload(
            ObjectMapper objectMapper,
            String network,
            String errorCode,
            UUID workspaceId,
            UUID postId,
            UUID channelId,
            UUID publicationId,
            String errorMessage) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("network", network == null ? "" : network);
        body.put("result", errorCode == null ? "" : errorCode);
        body.put("workspaceId", workspaceId == null ? "" : workspaceId.toString());
        body.put("postId", postId == null ? "" : postId.toString());
        body.put("channelId", channelId == null ? "" : channelId.toString());
        body.put("publicationId", publicationId == null ? "" : publicationId.toString());
        body.put("errorCode", errorCode == null ? "" : errorCode);
        body.put("errorMessage", errorMessage == null ? "" : errorMessage);
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
