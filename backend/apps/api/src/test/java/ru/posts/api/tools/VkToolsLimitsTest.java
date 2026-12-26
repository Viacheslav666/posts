package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.posts.api.error.ApiException;
import ru.posts.api.web.dto.tools.VkToolsDtos;

class VkToolsLimitsTest {

    @Test
    void documentsSafePerRunCaps() {
        assertThat(VkToolsLimits.USER_TOKEN_REQUESTS_PER_SECOND).isEqualTo(3);
        assertThat(VkToolsLimits.maxItems("wall_delete")).isEqualTo(1000);
        assertThat(VkToolsLimits.maxItems("photos_delete")).isEqualTo(1000);
        assertThat(VkToolsLimits.maxItems("videos_delete")).isEqualTo(200);
        assertThat(VkToolsLimits.maxItems("members_cleanup")).isEqualTo(500);
        assertThat(VkToolsLimits.WALL_LINKS_MAX).isEqualTo(1000);
        assertThat(VkToolsLimits.GROUPS_EXPORT_MAX).isEqualTo(1000);
    }

    @Test
    void rejectsLimitAboveToolCap() {
        assertThatThrownBy(() -> VkToolsLimits.validate("wall_delete", filters(1001)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Максимум 1000")
                .hasMessageContaining("капчи");
        assertThatThrownBy(() -> VkToolsLimits.validate("photos_delete", filters(1001)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("фотографий");
        assertThatThrownBy(() -> VkToolsLimits.validate("videos_delete", filters(201)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Максимум 200");
        assertThatThrownBy(() -> VkToolsLimits.validate("members_cleanup", filters(501)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Максимум 500");
    }

    @Test
    void acceptsLimitAtCapAndMissingLimit() {
        VkToolsLimits.validate("wall_delete", filters(1000));
        VkToolsLimits.validate("photos_delete", (VkToolsDtos.ScanFilters) null);
        assertThat(VkToolsLimits.resolveCap("videos_delete", null, 200)).isEqualTo(200);
        assertThat(VkToolsLimits.resolveCap("wall_delete", null, 100)).isEqualTo(100);
    }

    @Test
    void rejectsTooManyWallLinks() {
        List<String> links = java.util.stream.IntStream.range(0, 1001)
                .mapToObj(i -> "https://vk.com/wall-1_" + i)
                .toList();
        VkToolsDtos.ScanFilters filters = new VkToolsDtos.ScanFilters(
                null, null, null, null, null, null, null, "links", links, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> VkToolsLimits.validate("wall_delete", filters))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("1000 ссылок");
    }

    @Test
    void pauseMessageReportsPartialProgress() {
        VkToolsVkException captcha = new VkToolsVkException(14, "wall.delete", "captcha");
        String message = VkToolsLimits.pauseMessage(captcha, 120, 80, 120);
        assertThat(message).contains("Обработано: 120");
        assertThat(message).contains("осталось: 80");
        assertThat(message).contains("VK запросил капчу");
        assertThat(message).contains("отступом 120");
        assertThat(message).doesNotContain("—");

        VkToolsVkException flood = new VkToolsVkException(9, "photos.delete", "flood");
        assertThat(VkToolsLimits.pauseMessage(flood, 10, 5, null)).contains("flood-лимит VK");

        VkToolsVkException quota = new VkToolsVkException(29, "video.delete", "quota");
        assertThat(VkToolsLimits.pauseMessage(quota, 3, 7, null)).contains("количественный лимит");
    }

    private static VkToolsDtos.ScanFilters filters(int limit) {
        return new VkToolsDtos.ScanFilters(
                null, null, null, null, null, limit, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
