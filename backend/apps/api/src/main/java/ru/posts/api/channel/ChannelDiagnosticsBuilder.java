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
        return build(
                channelStatus,
                grantedScopes,
                lastSuccessAt,
                lastError,
                liveProbe,
                identityOk,
                identityErrorCode,
                photosScope,
                photoProbeOk,
                photoProbeDetail,
                true,
                java.util.Set.of());
    }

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
            String photoProbeDetail,
            boolean scopesConfirmed,
            Set<String> requestedScopes) {
        return build(
                channelStatus,
                grantedScopes,
                lastSuccessAt,
                lastError,
                liveProbe,
                identityOk,
                identityErrorCode,
                photosScope,
                photoProbeOk,
                photoProbeDetail,
                scopesConfirmed,
                requestedScopes,
                java.util.Set.of());
    }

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
            String photoProbeDetail,
            boolean scopesConfirmed,
            Set<String> requestedScopes,
            Set<String> lostScopes) {
        List<ChannelDtos.ChannelPermissionCheck> permissions = new ArrayList<>();
        permissions.add(scopeRow(
                "wall",
                true,
                grantedScopes,
                requestedScopes,
                lostScopes,
                scopesConfirmed,
                "Нужно для публикации текста."));
        permissions.add(scopeRow(
                "groups",
                true,
                grantedScopes,
                requestedScopes,
                lostScopes,
                scopesConfirmed,
                "Нужно, чтобы видеть сообщества."));
        permissions.add(scopeRow(
                "photos",
                false,
                grantedScopes,
                requestedScopes,
                lostScopes,
                scopesConfirmed,
                mediaNote("Нужно для фото.", requestedScopes, "photos")));
        permissions.add(scopeRow(
                "video",
                false,
                grantedScopes,
                requestedScopes,
                lostScopes,
                scopesConfirmed,
                mediaNote("Нужно для видео.", requestedScopes, "video")));
        permissions.add(scopeRow(
                "docs",
                false,
                grantedScopes,
                requestedScopes,
                lostScopes,
                scopesConfirmed,
                mediaNote("Нужно для файлов.", requestedScopes, "docs")));
        permissions.add(scopeRow(
                "stories", false, grantedScopes, requestedScopes, lostScopes, scopesConfirmed, "Нужно для историй."));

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
        if (!scopesConfirmed) {
            summary = summary + " Права текущего токена не подтверждены.";
        }
        if (!VkErrorPolicy.hasScope(grantedScopes, "wall")) {
            summary = summary + " Право wall не выдано: публикация на стену недоступна.";
        }
        String safeError = VkConnectionLabels.sanitize(lastError);
        return new ChannelDtos.ChannelDiagnostics(
                channelStatus == null ? "unknown" : channelStatus,
                permissions,
                publishing,
                lastSuccessAt,
                safeError,
                summary,
                reauth,
                photoProbeOk != null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                VkConnectionLabels.errorExplanation(null, null, safeError));
    }

    public static ChannelDtos.ChannelDiagnostics withAccount(
            ChannelDtos.ChannelDiagnostics base,
            String connectionState,
            java.time.Instant lastRefreshAt,
            java.time.Instant tokenExpiresAt,
            int linkedGroupCount,
            int waitingPermissionsCount,
            int overdueWaitingCount,
            boolean canResumePublications,
            String errorExplanation) {
        return new ChannelDtos.ChannelDiagnostics(
                base.connectionStatus(),
                base.permissions(),
                base.publishingAvailability(),
                base.lastSuccessfulPublicationAt(),
                base.lastError(),
                base.verifiedSummary(),
                base.reauthRecommended(),
                base.photoProbeRan(),
                connectionState,
                VkConnectionLabels.connectionStateLabel(connectionState),
                lastRefreshAt,
                tokenExpiresAt,
                linkedGroupCount,
                waitingPermissionsCount,
                overdueWaitingCount,
                canResumePublications,
                errorExplanation);
    }

    private static String mediaNote(String needed, Set<String> requested, String scope) {
        if (VkErrorPolicy.hasScope(requested, scope)) {
            return needed;
        }
        return needed + " Сейчас не запрашивается при подключении.";
    }

    static List<ChannelDtos.ChannelPermissionCheck> permissionRows(
            Set<String> granted, Set<String> requested, Set<String> lost, boolean confirmed) {
        List<ChannelDtos.ChannelPermissionCheck> permissions = new ArrayList<>();
        permissions.add(scopeRow("wall", true, granted, requested, lost, confirmed, "Нужно для публикации текста."));
        permissions.add(
                scopeRow("groups", true, granted, requested, lost, confirmed, "Нужно, чтобы видеть сообщества."));
        permissions.add(scopeRow(
                "photos",
                false,
                granted,
                requested,
                lost,
                confirmed,
                mediaNote("Нужно для фото.", requested, "photos")));
        permissions.add(scopeRow(
                "video",
                false,
                granted,
                requested,
                lost,
                confirmed,
                mediaNote("Нужно для видео.", requested, "video")));
        permissions.add(scopeRow(
                "docs", false, granted, requested, lost, confirmed, mediaNote("Нужно для файлов.", requested, "docs")));
        return permissions;
    }

    private static ChannelDtos.ChannelPermissionCheck scopeRow(
            String scope,
            boolean requiredForText,
            Set<String> granted,
            Set<String> requested,
            Set<String> lost,
            boolean confirmed,
            String note) {
        boolean has = VkErrorPolicy.hasScope(granted, scope);
        boolean asked = VkErrorPolicy.hasScope(requested, scope);
        boolean lostAfterRefresh = VkErrorPolicy.hasScope(lost, scope);
        String provenance;
        if (has && confirmed) {
            provenance = " Провайдер вернул это право. Сохранённое право не доказывает, что метод разрешён.";
        } else if (has) {
            provenance = " Последнее известное право. Для текущего токена не подтверждено.";
        } else if (asked) {
            provenance = " Запрошено при подключении. Провайдер его не вернул.";
        } else {
            provenance = " Права нет.";
        }
        String status = VkConnectionLabels.permissionStatus(has, confirmed, lostAfterRefresh, asked);
        return new ChannelDtos.ChannelPermissionCheck(
                scope,
                requiredForText,
                has,
                note + provenance,
                status,
                VkConnectionLabels.permissionStatusLabel(status));
    }
}
