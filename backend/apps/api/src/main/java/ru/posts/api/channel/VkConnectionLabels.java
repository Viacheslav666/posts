package ru.posts.api.channel;

import ru.posts.common.log.SecretRedactor;
import ru.posts.security.oauth.VkScopeLedger;

/** Russian labels and safe error explanations for VK connection diagnostics. */
public final class VkConnectionLabels {

    private VkConnectionLabels() {}

    public static String connectionStateLabel(String state) {
        if (state == null || state.isBlank()) {
            return "неизвестно";
        }
        return switch (state) {
            case VkScopeLedger.ACTIVE -> "активно";
            case VkScopeLedger.SCOPES_UNCONFIRMED -> "неподтверждённые права";
            case VkScopeLedger.PARTIAL_PERMISSIONS -> "частичные права";
            case VkScopeLedger.MISSING_REQUIRED_SCOPES -> "требуется восстановление разрешений";
            case VkScopeLedger.REAUTH_REQUIRED -> "требуется переподключение";
            case VkScopeLedger.TEMPORARILY_BLOCKED -> "временно приостановлено";
            default -> "неизвестно";
        };
    }

    public static String permissionStatus(boolean granted, boolean confirmed, boolean lost, boolean requested) {
        if (lost) {
            return "lost_after_refresh";
        }
        if (granted && confirmed) {
            return "granted";
        }
        if (granted) {
            return "unconfirmed";
        }
        if (!requested) {
            return "not_requested";
        }
        return "missing";
    }

    public static String permissionStatusLabel(String status) {
        if (status == null) {
            return "не выдано";
        }
        return switch (status) {
            case "granted" -> "выдано";
            case "lost_after_refresh" -> "потеряно после обновления";
            case "not_requested" -> "не запрашивалось";
            case "unconfirmed" -> "не подтверждено";
            default -> "не выдано";
        };
    }

    public static String errorExplanation(String connectionState, String connectionReason, String lastError) {
        String safeError = sanitize(lastError);
        if (VkScopeLedger.REAUTH_REQUIRED.equals(connectionState)) {
            if ("refresh_scope_narrowed".equals(connectionReason)) {
                return "VK ID при обновлении токена вернул урезанный список прав без разрешений на публикацию. Переподключите ВКонтакте и выдайте нужные разрешения.";
            }
            return "VK ID больше не принимает текущий вход. Переподключите ВКонтакте и выдайте нужные разрешения.";
        }
        if (VkScopeLedger.MISSING_REQUIRED_SCOPES.equals(connectionState)) {
            return "После обновления токена пропало право публикации на стену. Переподключите ВКонтакте, чтобы восстановить разрешения.";
        }
        if (VkScopeLedger.PARTIAL_PERMISSIONS.equals(connectionState)) {
            return "После обновления токена пропала часть прав. Текстовые публикации могут продолжаться, посты с медиа ждут восстановления доступа.";
        }
        if (VkScopeLedger.SCOPES_UNCONFIRMED.equals(connectionState)) {
            return "VK ID не вернул список прав при обновлении токена. Последние известные права сохранены, но для текущего токена они не подтверждены.";
        }
        if (VkScopeLedger.TEMPORARILY_BLOCKED.equals(connectionState)) {
            if ("refresh_scope_narrowed_retrying".equals(connectionReason)) {
                return "VK ID при обновлении токена вернул урезанный список прав. Публикации временно приостановлены, выполняется автоматический повтор обновления токена.";
            }
            return "Обновление токена не завершилось. Публикации временно приостановлены. Если статус не восстановится, переподключите ВКонтакте.";
        }
        if ("refresh_timeout".equals(connectionReason) || "invalid_grant".equals(connectionReason)) {
            return errorExplanation(
                    "invalid_grant".equals(connectionReason)
                            ? VkScopeLedger.REAUTH_REQUIRED
                            : VkScopeLedger.TEMPORARILY_BLOCKED,
                    connectionReason,
                    lastError);
        }
        if (safeError != null && !safeError.isBlank()) {
            return safeError;
        }
        return "Ошибок подключения нет.";
    }

    public static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String redacted = SecretRedactor.redact(raw);
        if (looksTechnical(redacted)) {
            return "Публикация остановилась из-за ошибки доступа. Проверьте разрешения ВКонтакте или переподключите аккаунт.";
        }
        return redacted;
    }

    private static boolean looksTechnical(String value) {
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("exception")
                || lower.contains("stacktrace")
                || lower.contains("\tat ")
                || lower.contains("access_token")
                || lower.contains("refresh_token")
                || value.contains("vk1.")
                || value.contains("vk2.");
    }
}
