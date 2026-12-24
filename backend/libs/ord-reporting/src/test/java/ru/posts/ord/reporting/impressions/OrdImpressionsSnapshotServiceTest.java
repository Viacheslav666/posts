package ru.posts.ord.reporting.impressions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.OrdCreativeEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.OrdCreativeRepository;
import ru.posts.persistence.repository.PublicationRepository;

class OrdImpressionsSnapshotServiceTest {

    private OrdCreativeRepository creatives;
    private PublicationRepository publications;
    private OrdImpressionsFetcher fetcher;
    private OrdImpressionsSnapshotService service;

    @BeforeEach
    void setUp() {
        creatives = mock(OrdCreativeRepository.class);
        publications = mock(PublicationRepository.class);
        fetcher = mock(OrdImpressionsFetcher.class);
        service = new OrdImpressionsSnapshotService(creatives, publications, fetcher);
        when(creatives.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void snapshotBeforeDeletePersistsLiveViewsAsFinal() {
        UUID postId = UUID.randomUUID();
        OrdCreativeEntity creative = creative(postId, 10);
        PublicationEntity publication = publication(postId, "101");
        when(creatives.findByPostId(postId)).thenReturn(List.of(creative));
        when(publications.findByPostId(postId)).thenReturn(List.of(publication));
        when(fetcher.fetch(publication, false)).thenReturn(new OrdImpressionsFetcher.Impression(42, "vk_api"));

        long stored = service.snapshotPostBeforeDelete(postId);

        assertThat(stored).isEqualTo(42);
        assertThat(creative.getCachedImpressions()).isEqualTo(42);
        assertThat(creative.getFinalImpressions()).isEqualTo(42);
        assertThat(creative.getFinalImpressionsSource()).isEqualTo("vk_api");
    }

    @Test
    void cacheNeverDropsWhenLiveViewsDisappear() {
        UUID postId = UUID.randomUUID();
        OrdCreativeEntity creative = creative(postId, 80);
        PublicationEntity publication = publication(postId, "101");
        when(creatives.findActiveMarkedWithErid()).thenReturn(List.of(creative));
        when(publications.findByPostId(postId)).thenReturn(List.of(publication));
        when(fetcher.fetch(any(), anyBoolean())).thenReturn(new OrdImpressionsFetcher.Impression(0, "unavailable"));

        service.snapshotActiveMarkedPosts();

        assertThat(creative.getCachedImpressions()).isEqualTo(80);
        assertThat(creative.getFinalImpressions()).isNull();
    }

    @Test
    void reportFallsBackToSnapshotWhenLiveIsZeroOrUnavailable() {
        OrdCreativeEntity creative = creative(UUID.randomUUID(), 15);
        creative.setFinalImpressions(90L);

        OrdImpressionsSnapshotService.Resolved unavailable =
                OrdImpressionsSnapshotService.resolveForReport(0, "unavailable", creative);
        OrdImpressionsSnapshotService.Resolved zeroLive =
                OrdImpressionsSnapshotService.resolveForReport(0, "vk_api", creative);

        assertThat(unavailable.count()).isEqualTo(90);
        assertThat(unavailable.source()).isEqualTo("snapshot");
        assertThat(zeroLive.count()).isEqualTo(90);
        assertThat(zeroLive.source()).isEqualTo("snapshot");
    }

    private static OrdCreativeEntity creative(UUID postId, long cached) {
        OrdCreativeEntity creative = new OrdCreativeEntity();
        creative.setId(UUID.randomUUID());
        creative.setPostId(postId);
        creative.setErid("erid-1");
        creative.setStatus("registered");
        creative.setCachedImpressions(cached);
        return creative;
    }

    private static PublicationEntity publication(UUID postId, String remoteId) {
        PublicationEntity publication = new PublicationEntity();
        publication.setId(UUID.randomUUID());
        publication.setPostId(postId);
        publication.setRemotePostId(remoteId);
        publication.setState("succeeded");
        return publication;
    }
}
