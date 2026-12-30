package ru.posts.publisher.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import ru.posts.social.vk.VkWallPostGate;

/**
 * Payload and Russian copy for {@code publication.failed}.
 *
 * <p>The same error code and message are stored on the publication (API), on the attempt (history)
 * and in this notification payload.
 */
public final class PublicationFailedEvent {

    public static final String WALL_SCOPE_DENIED =
            "VK запретил публикацию на стену с текущими правами. Проверьте права подключения; если повторное подключение не помогло, проверьте доступ приложения к публикации";

    private PublicationFailedEvent() {}

    public static String russianMessage(String network, String errorCode, String raw) {
        if ("vk_auth_unconfirmed".equals(errorCode))
            return "ВКонтакте отклонил запрос. Публикация ожидает проверки доступа.";
        if ("vk_channel_blocked".equals(errorCode)) return "Для группы требуется проверка доступа. Пост сохранён.";
        if (VkWallPostGate.isCommunityWallDenial(raw)) {
            return VkWallPostGate.COMMUNITY_WALL_MESSAGE;
        }
        if (VkWallPostGate.isBlockMessage(raw)) {
            return VkWallPostGate.BLOCK_MESSAGE;
        }
        if ("no_permissions".equals(errorCode) || VkWallPostGate.PROFILE_TYPE_ERROR.equals(errorCode)) {
            if ("vk".equals(network)) {
                return VkWallPostGate.BLOCK_MESSAGE;
            }
            return "Недостаточно прав для публикации. Переподключите канал.";
        }
        String code = errorCode == null ? "" : errorCode;
        if ("token_scope_denied:wall".equals(code) || code.startsWith("token_scope_denied:wall")) {
            return WALL_SCOPE_DENIED;
        }
        if (code.startsWith("missing_scope:")) {
            String scope = code.substring("missing_scope:".length());
            return switch (scope) {
                case "photos" -> "Фото недоступны: у токена нет права photos. Вложение сохранено.";
                case "video" -> "Видео недоступно: у токена нет права video. Вложение сохранено.";
                case "docs" -> "Документ недоступен: у токена нет права docs. Вложение сохранено.";
                case "wall" -> "Публикация на стену недоступна: у токена нет права wall. Черновик сохранён.";
                case "stories" -> "Истории недоступны: у токена нет права stories.";
                default -> "Не хватает права " + scope + ". Черновик сохранён.";
            };
        }
        if ("vk_denied:photos.upload".equals(code)) return "ВКонтакте не принял фотографию. Пост сохранён.";
        if (code.startsWith("vk_unknown:") || code.startsWith("vk_denied:")) {
            return "ВКонтакте отклонил запрос. Причина не определена. Повторное подключение не требуется.";
        }
        if ("community_access".equals(code) || "channel_access".equals(code) || code.startsWith("channel_access")) {
            return "Нет доступа к этому сообществу. Проверьте, что вы администратор.";
        }
        if ("reconcile_inconclusive".equals(code)) {
            return "Не удалось подтвердить, что пост опубликован. Повторная отправка остановлена, чтобы не создать дубль. Черновик сохранён.";
        }
        if ("token_expired".equals(code)) {
            return "Срок действия токена истёк. Переподключите канал.";
        }
        if ("token_revoked".equals(code)) {
            return "Токен отозван. Переподключите канал.";
        }
        if ("vk_clips_unavailable".equals(code)) {
            return "Клипы недоступны для этого приложения.";
        }
        if ("vk_birthdays_forbidden".equals(code) || code.contains("groups.getMembers")) {
            return "Список участников недоступен для этого сообщества.";
        }
        return switch (code) {
            case "media_storage_unconfigured" -> "Хранилище недоступно. Пост сохранён.";
            case "media_storage_forbidden" -> "Сервис не смог прочитать вложение. Обратитесь в поддержку.";
            case "media_object_missing" -> "Файл не найден. Загрузите вложение заново.";
            case "media_integrity_failed" -> "Не удалось проверить файл. Загрузите его заново.";
            case "media_size_limit" -> "Вложение или альбом слишком велик для отправки. Пост сохранён.";
            case "media_read_retryable" -> "Временно не удалось получить файл.";
            case "media_upload_rejected" -> "Соцсеть не приняла вложение. Пост сохранён.";
            case "auth" -> "Канал нужно переподключить: доступ отклонён.";
            case "attempts_exhausted" -> "Не удалось опубликовать после нескольких попыток.";
            case "permanent" -> "Публикация отклонена и не будет повторена.";
            case "rate_limited" -> "ВКонтакте ограничил частоту запросов. Повторим позже.";
            default -> "Не удалось опубликовать пост.";
        };
    }

    /** Permission and inconclusive failures keep the post body for a manual retry. */
    public static boolean retainsDraft(String errorCode) {
        if (errorCode == null) {
            return false;
        }
        return errorCode.startsWith("media_")
                || "vk_denied:photos.upload".equals(errorCode)
                || errorCode.startsWith("token_scope_denied")
                || errorCode.startsWith("missing_scope:")
                || errorCode.startsWith("vk_unknown:")
                || "reconcile_inconclusive".equals(errorCode);
    }

    /** Short next step shown next to a failed publication. */
    public static String recommendation(String errorCode) {
        String code = errorCode == null ? "" : errorCode;
        if ("token_scope_denied:wall".equals(code) || code.startsWith("token_scope_denied:wall")) {
            return "Проверьте права подключения. Если повторное подключение не помогло, проверьте доступ приложения к публикации. Текст и вложения менять не нужно.";
        }
        if ("vk_denied:photos.upload".equals(code)) return "Проверьте фотографию перед повторной отправкой.";
        if (code.startsWith("missing_scope:photos") || code.startsWith("vk_unknown:photos")) {
            return "Вложение сохранено. Опубликуйте текст без фото вручную или подключите право photos. Само вложение не удаляется.";
        }
        if (code.startsWith("missing_scope:video") || code.startsWith("vk_unknown:video")) {
            return "Вложение сохранено. Опубликуйте текст без видео вручную или подключите право video. Само вложение не удаляется.";
        }
        if (code.startsWith("missing_scope:")) {
            return "Черновик и вложения сохранены. Подключите недостающее право и повторите эту публикацию вручную.";
        }
        if (code.startsWith("vk_unknown:") || code.startsWith("vk_denied:") || "vk_clips_unavailable".equals(code)) {
            return "Повторное подключение канала не требуется. Если поста нет на стене, повторите публикацию вручную.";
        }
        if ("reconcile_inconclusive".equals(code)) {
            return "Проверьте стену. Если поста нет, повторите публикацию вручную.";
        }
        if ("community_access".equals(code) || "channel_access".equals(code)) {
            return "Проверьте права администратора сообщества.";
        }
        if ("token_expired".equals(code) || "token_revoked".equals(code) || "auth".equals(code)) {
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
        String recommendation = recommendation(errorCode);
        if (recommendation != null) {
            body.put("recommendation", recommendation);
        }
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
