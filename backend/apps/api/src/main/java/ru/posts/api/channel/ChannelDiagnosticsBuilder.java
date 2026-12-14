package ru.posts.api.channel;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import ru.posts.api.web.dto.channel.ChannelDtos;
import ru.posts.social.vk.VkErrorPolicy;

/** Builds an honest VK channel diagnostic from stored scopes and an optional live probe. */
public final class ChannelDiagnosticsBuilder {

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.of("Europe/Moscow"));

    private ChannelDiagnosticsBuilder() {}

    public static ChannelDtos.ChannelDiagnostics build(
            String channelStatus,
            Set<String> grantedScopes,
            Instant lastSuccessAt,
            String lastError,
            boolean liveProbe,
            boolean identityOk,
            Integer identityErrorCode,
            boolean photosScope,
            Boolean photoProbeOk,
            String photoProbeDetail) {
        List<ChannelDtos.ChannelPermissionCheck> permissions = new ArrayList<>();
        permissions.add(scopeRow("wall", true, grantedScopes, "Нужно для публикации текста."));
        permissions.add(scopeRow("groups", true, grantedScopes, "Нужно, чтобы видеть сообщества."));
        permissions.add(
                scopeRow("photos", false, grantedScopes, "Нужно для фото. Сейчас не запрашивается при подключении."));
        permissions.add(
                scopeRow("video", false, grantedScopes, "Нужно для видео. Сейчас не запрашивается при подключении."));
        permissions.add(
                scopeRow("docs", false, grantedScopes, "Нужно для файлов. Сейчас не запрашивается при подключении."));
        permissions.add(scopeRow("stories", false, grantedScopes, "Нужно для историй."));

        boolean tokenInvalid = identityErrorCode != null && identityErrorCode == 5;
        boolean reauth = "reauth_required".equals(channelStatus) || tokenInvalid;
        String publishing;
        if (lastSuccessAt != null) {
            publishing = "Последняя успешная публикация: " + WHEN.format(lastSuccessAt) + " (МСК).";
        } else {
            publishing = "Публикация не подтверждена. Проверка не создаёт пост.";
        }
        String summary;
        if (!liveProbe) {
            summary = "Это данные из базы. ВКонтакте сейчас не вызывался.";
        } else if (identityOk && Boolean.TRUE.equals(photoProbeOk)) {
            summary = "Вызваны groups.getById и photos.getWallUploadServer. Пост не создавался.";
        } else if (identityOk && !photosScope) {
            summary = "Вызван groups.getById. photos.getWallUploadServer не вызывался: у токена нет права photos.";
        } else if (identityOk) {
            summary = "Вызван groups.getById. photos.getWallUploadServer: "
                    + (photoProbeDetail == null ? "ошибка" : photoProbeDetail);
        } else if (tokenInvalid) {
            summary = "Токен отклонён (ошибка 5). Нужно переподключить канал.";
        } else {
            summary = "groups.getById не прошёл"
                    + (identityErrorCode == null ? "" : " (код " + identityErrorCode + ")")
                    + ". Канал не переведён в статус переподключения из-за этой ошибки.";
        }
        return new ChannelDtos.ChannelDiagnostics(
                channelStatus == null ? "unknown" : channelStatus,
                permissions,
                publishing,
                lastSuccessAt,
                lastError,
                summary,
                reauth,
                photoProbeOk != null);
    }

    private static ChannelDtos.ChannelPermissionCheck scopeRow(
            String scope, boolean requiredForText, Set<String> granted, String note) {
        boolean has = VkErrorPolicy.hasScope(granted, scope);
        String text = has ? note + " Право есть." : note + " Права нет.";
        return new ChannelDtos.ChannelPermissionCheck(scope, requiredForText, has, text);
    }
}
