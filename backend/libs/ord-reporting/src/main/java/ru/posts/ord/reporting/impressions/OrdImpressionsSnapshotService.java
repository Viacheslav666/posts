package ru.posts.ord.reporting.impressions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.entity.OrdCreativeEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.OrdCreativeRepository;
import ru.posts.persistence.repository.PublicationRepository;

/**
 * Caches live VK/OK impressions for marked posts and freezes a final snapshot before {@code
 * wall.delete}. Views never decrease: each write stores {@code max(cached, live)}.
 */
@Profile("!openapi")
@Service
public class OrdImpressionsSnapshotService {

    private static final Logger log = LoggerFactory.getLogger(OrdImpressionsSnapshotService.class);

    public record Resolved(long count, String source) {}

    private final OrdCreativeRepository creativeRepository;
    private final PublicationRepository publicationRepository;
    private final OrdImpressionsFetcher impressionsFetcher;

    public OrdImpressionsSnapshotService(
            OrdCreativeRepository creativeRepository,
            PublicationRepository publicationRepository,
            OrdImpressionsFetcher impressionsFetcher) {
        this.creativeRepository = creativeRepository;
        this.publicationRepository = publicationRepository;
        this.impressionsFetcher = impressionsFetcher;
    }

    /** Periodic cache for active marked posts that still have an erid. */
    @Transactional
    public int snapshotActiveMarkedPosts() {
        int updated = 0;
        for (OrdCreativeEntity creative : creativeRepository.findActiveMarkedWithErid()) {
            if (snapshotCreative(creative, false)) {
                updated++;
            }
        }
        if (updated > 0) {
            log.info("ORD impressions cache updated creatives={}", updated);
        }
        return updated;
    }

    /** Fetch live views and persist the final snapshot. Call this before {@code wall.delete}. */
    @Transactional
    public long snapshotPostBeforeDelete(UUID postId) {
        if (postId == null) {
            return 0L;
        }
        long total = 0L;
        for (OrdCreativeEntity creative : creativeRepository.findByPostId(postId)) {
            snapshotCreative(creative, true);
            total = Math.max(total, remembered(creative));
        }
        return total;
    }

    public static Resolved resolveForReport(long liveCount, String liveSource, OrdCreativeEntity creative) {
        long remembered = remembered(creative);
        boolean liveMissing = liveSource == null || "unavailable".equals(liveSource) || liveCount <= 0;
        if (liveMissing && remembered > 0) {
            String source = creative != null && creative.getFinalImpressions() != null ? "snapshot" : "cached";
            return new Resolved(remembered, source);
        }
        long chosen = Math.max(Math.max(0L, liveCount), remembered);
        String source = liveSource == null || liveSource.isBlank() ? "unavailable" : liveSource;
        if (chosen > liveCount && remembered > 0) {
            source = creative != null && creative.getFinalImpressions() != null ? "snapshot" : "cached";
        }
        return new Resolved(chosen, source);
    }

    static long remembered(OrdCreativeEntity creative) {
        if (creative == null) {
            return 0L;
        }
        long cached = Math.max(0L, creative.getCachedImpressions());
        long fin = creative.getFinalImpressions() == null ? 0L : Math.max(0L, creative.getFinalImpressions());
        return Math.max(cached, fin);
    }

    static long maxViews(long cached, long live) {
        return Math.max(Math.max(0L, cached), Math.max(0L, live));
    }

    private boolean snapshotCreative(OrdCreativeEntity creative, boolean asFinal) {
        if (creative == null || creative.getPostId() == null) {
            return false;
        }
        LiveFetch live = fetchLive(creative.getPostId());
        Instant now = Instant.now();
        long nextCached = maxViews(creative.getCachedImpressions(), live.count());
        boolean dirty = false;
        if (nextCached != creative.getCachedImpressions() || creative.getCachedImpressionsAt() == null) {
            creative.setCachedImpressions(nextCached);
            creative.setCachedImpressionsAt(now);
            dirty = true;
        } else if (live.available()) {
            creative.setCachedImpressionsAt(now);
            dirty = true;
        }
        if (asFinal) {
            long previousFinal = creative.getFinalImpressions() == null ? 0L : creative.getFinalImpressions();
            long nextFinal = maxViews(previousFinal, nextCached);
            creative.setFinalImpressions(nextFinal);
            creative.setFinalImpressionsAt(now);
            creative.setFinalImpressionsSource(live.available() ? live.source() : "cached");
            dirty = true;
        }
        if (dirty) {
            creative.setUpdatedAt(now);
            creativeRepository.save(creative);
        }
        return dirty;
    }

    private LiveFetch fetchLive(UUID postId) {
        long total = 0L;
        boolean any = false;
        String source = "unavailable";
        List<PublicationEntity> publications = publicationRepository.findByPostId(postId);
        for (PublicationEntity publication : publications) {
            if (publication.getRemotePostId() == null
                    || publication.getRemotePostId().isBlank()) {
                continue;
            }
            boolean story = publication.getRemotePostId().startsWith("story:");
            try {
                OrdImpressionsFetcher.Impression impression = impressionsFetcher.fetch(publication, story);
                if (impression != null && !"unavailable".equals(impression.source())) {
                    total += Math.max(0L, impression.count());
                    any = true;
                    source = impression.source();
                }
            } catch (RuntimeException ex) {
                log.warn(
                        "ORD impressions fetch failed postId={} publicationId={}: {}",
                        postId,
                        publication.getId(),
                        ex.toString());
            }
        }
        return new LiveFetch(total, any, source);
    }

    private record LiveFetch(long count, boolean available, String source) {}
}
