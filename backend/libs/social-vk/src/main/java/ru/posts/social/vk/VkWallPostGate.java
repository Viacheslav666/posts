package ru.posts.social.vk;

import java.util.Locale;

/**
 * VK ID user tokens ({@code vk2.a.*} from id.vk.ru) cannot call {@code wall.post} on a personal
 * profile (error 1051). Reconnecting through the same VK ID flow does not change that.
 */
public final class VkWallPostGate {

    public static final String BLOCK_MESSAGE =
            "Публикация на личную страницу ВКонтакте недоступна при подключении через VK ID. Личную страницу можно отключить. Сообщества это не затрагивает.";

    /** VK 1051 on a community wall: the token lost {@code wall}, not a personal-page restriction. */
    public static final String COMMUNITY_WALL_MESSAGE =
            "Токен VK потерял права на публикацию в сообщество (wall). Переподключите VK-аккаунт в разделе «Каналы» и повторите публикацию.";

    public static final String VK_ID_TOKEN_PREFIX = "vk2.a.";

    /** VK: method is not available for this profile type. */
    public static final String PROFILE_TYPE_ERROR = "1051";

    private VkWallPostGate() {}

    public static boolean isVkIdToken(String accessToken) {
        return accessToken != null && accessToken.startsWith(VK_ID_TOKEN_PREFIX);
    }

    /** Matches the current personal-page denial and the previous reconnect wording. */
    public static boolean isBlockMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        return raw.contains(BLOCK_MESSAGE)
                || raw.contains("VK не разрешает публикацию")
                || raw.contains("личную страницу ВКонтакте");
    }

    public static boolean isCommunityWallDenial(String raw) {
        return raw != null && raw.contains(COMMUNITY_WALL_MESSAGE);
    }

    /**
     * VK {@code 1051} on {@code wall.post}: personal profile ({@code owner_id > 0}) keeps the
     * personal-page copy; a community ({@code owner_id < 0}) gets the wall-scope reconnect copy.
     */
    public static String profileTypeErrorMessage(String externalId, String channelType) {
        return isPersonalProfile(externalId, channelType) ? BLOCK_MESSAGE : COMMUNITY_WALL_MESSAGE;
    }

    /**
     * Personal profile: explicit type {@code profile}, or a non-community owner id (not negative)
     * when the type is not a group/page.
     */
    public static boolean isPersonalProfile(String externalId, String channelType) {
        String type = normalizeType(channelType);
        if ("profile".equals(type)) {
            return true;
        }
        if ("group".equals(type) || "page".equals(type)) {
            return false;
        }
        return externalId != null && !externalId.isBlank() && !externalId.trim().startsWith("-");
    }

    /** {@code from_group=1} only for a community wall, never for a personal profile. */
    public static boolean postFromGroup(String externalId, String channelType) {
        if (isPersonalProfile(externalId, channelType)) {
            return false;
        }
        String type = normalizeType(channelType);
        if ("group".equals(type) || "page".equals(type)) {
            return true;
        }
        return externalId != null && externalId.trim().startsWith("-");
    }

    /** VK ID token on a personal profile cannot call wall.post. */
    public static boolean cannotPost(String accessToken, String externalId, String channelType) {
        return isVkIdToken(accessToken) && isPersonalProfile(externalId, channelType);
    }

    /** Channel already rejected with 1051 (status {@code no_permissions}). */
    public static boolean blockedByPriorDenial(String channelStatus) {
        return channelStatus != null && "no_permissions".equalsIgnoreCase(channelStatus.trim());
    }

    public static boolean blocked(String accessToken, String externalId, String channelType, String channelStatus) {
        return blockedByPriorDenial(channelStatus) || cannotPost(accessToken, externalId, channelType);
    }

    private static String normalizeType(String channelType) {
        return channelType == null ? "" : channelType.trim().toLowerCase(Locale.ROOT);
    }
}
