package ru.posts.api.tools;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.tools.VkToolsDtos;

/**
 * Safe per-run caps for VK useful tools.
 *
 * <p>Official VK API limits (dev.vk.com): a user token may send at most 3 requests per second
 * (error 6). Quantitative flood limits on mutating methods are not published; exceeding them
 * yields captcha (14), flood control (9) or a method quota (29). Caps below keep one launch
 * inside a conservative budget so a bulk cleanup does not trigger those errors.
 */
public final class VkToolsLimits {

    public static final int USER_TOKEN_REQUESTS_PER_SECOND = 3;
    public static final int WALL_DELETE_MAX = 1000;
    public static final int PHOTOS_DELETE_MAX = 1000;
    public static final int VIDEOS_DELETE_MAX = 200;
    public static final int MEMBERS_CLEANUP_MAX = 500;
    public static final int WALL_LINKS_MAX = 1000;
    public static final int GROUPS_EXPORT_MAX = 1000;
    public static final int WALL_GET_PAGE_MAX = 100;
    public static final int PHOTOS_GET_PAGE_MAX = 1000;
    public static final int VIDEO_GET_PAGE_MAX = 200;
    public static final int GROUPS_GET_MEMBERS_PAGE_MAX = 1000;
    public static final int WALL_GET_BY_ID_BATCH_MAX = 100;
    public static final int GLOBAL_ITEM_MAX = 1000;

    private VkToolsLimits() {}

    public static int maxItems(String tool) {
        return switch (tool) {
            case "wall_delete" -> WALL_DELETE_MAX;
            case "photos_delete" -> PHOTOS_DELETE_MAX;
            case "videos_delete" -> VIDEOS_DELETE_MAX;
            case "members_cleanup" -> MEMBERS_CLEANUP_MAX;
            default -> GLOBAL_ITEM_MAX;
        };
    }

    public static String itemNoun(String tool) {
        return switch (tool) {
            case "wall_delete" -> "постов";
            case "photos_delete" -> "фотографий";
            case "videos_delete" -> "видеозаписей";
            case "members_cleanup" -> "участников";
            default -> "объектов";
        };
    }

    public static void validate(String tool, VkToolsDtos.ScanFilters filters) {
        if (filters == null) {
            return;
        }
        validateLimit(tool, filters.limit());
        validateOffset(filters.offset());
        validateLinks(tool, filters.links());
    }

    public static void validate(String tool, Map<String, Object> filters) {
        if (filters == null || filters.isEmpty()) {
            return;
        }
        validateLimit(tool, VkToolsFilters.integer(filters, "limit"));
        validateOffset(VkToolsFilters.integer(filters, "offset"));
        validateLinks(tool, VkToolsFilters.strings(filters, "links"));
    }

    public static int resolveCap(String tool, Integer requested, int defaultWhenMissing) {
        int max = maxItems(tool);
        if (requested == null) {
            return Math.min(max, Math.max(defaultWhenMissing, 0));
        }
        validateLimit(tool, requested);
        return requested;
    }

    public static String pauseMessage(VkToolsVkException ex, int processed, int remaining, Integer nextOffset) {
        String reason;
        if (ex.captchaNeeded()) {
            reason = "VK запросил капчу";
        } else if (ex.floodControl()) {
            reason = "сработал flood-лимит VK";
        } else if (ex.rateLimitReached()) {
            reason = "достигнут количественный лимит метода VK";
        } else {
            reason = "VK ограничил частоту запросов";
        }
        StringBuilder message = new StringBuilder();
        message.append("Обработано: ")
                .append(processed)
                .append(", осталось: ")
                .append(Math.max(remaining, 0))
                .append(". ")
                .append(reason)
                .append(". Сделайте паузу и продолжите");
        if (nextOffset != null) {
            message.append(" с отступом ").append(nextOffset);
        } else {
            message.append(", возобновив задачу");
        }
        message.append('.');
        return message.toString();
    }

    private static void validateLimit(String tool, Integer limit) {
        if (limit == null) {
            return;
        }
        int max = maxItems(tool);
        if (limit < 1 || limit > max) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Максимум " + max + " " + itemNoun(tool) + " за один запуск. Защита от капчи и лимитов VK.");
        }
    }

    private static void validateOffset(Integer offset) {
        if (offset != null && offset < 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Отступ не может быть отрицательным");
        }
    }

    private static void validateLinks(String tool, List<String> links) {
        if (!"wall_delete".equals(tool) || links == null) {
            return;
        }
        if (links.size() > WALL_LINKS_MAX) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Максимум " + WALL_LINKS_MAX + " ссылок на посты за один запуск. Защита от капчи и лимитов VK.");
        }
    }
}
