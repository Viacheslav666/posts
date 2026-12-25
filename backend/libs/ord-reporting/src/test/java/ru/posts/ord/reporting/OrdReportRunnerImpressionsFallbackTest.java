package ru.posts.ord.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.ord.reporting.impressions.OrdImpressionsSnapshotService;
import ru.posts.persistence.entity.OrdCreativeEntity;

class OrdReportRunnerImpressionsFallbackTest {

    @Test
    void usesCachedImpressionsWhenVkReturnsUnavailable() {
        OrdCreativeEntity creative = new OrdCreativeEntity();
        creative.setId(UUID.randomUUID());
        creative.setCachedImpressions(120);

        OrdImpressionsSnapshotService.Resolved resolved =
                OrdReportRunner.impressionsForReport(0, "unavailable", creative);

        assertThat(resolved.count()).isEqualTo(120);
        assertThat(resolved.source()).isEqualTo("cached");
    }

    @Test
    void usesFinalSnapshotWhenPostWasDeletedAndLiveViewsAreZero() {
        OrdCreativeEntity creative = new OrdCreativeEntity();
        creative.setId(UUID.randomUUID());
        creative.setCachedImpressions(40);
        creative.setFinalImpressions(77L);

        OrdImpressionsSnapshotService.Resolved resolved = OrdReportRunner.impressionsForReport(0, "vk_api", creative);

        assertThat(resolved.count()).isEqualTo(77);
        assertThat(resolved.source()).isEqualTo("snapshot");
    }

    @Test
    void keepsLiveViewsWhenTheyAreHigherThanCache() {
        OrdCreativeEntity creative = new OrdCreativeEntity();
        creative.setCachedImpressions(10);

        OrdImpressionsSnapshotService.Resolved resolved = OrdReportRunner.impressionsForReport(25, "vk_api", creative);

        assertThat(resolved.count()).isEqualTo(25);
        assertThat(resolved.source()).isEqualTo("vk_api");
    }
}
