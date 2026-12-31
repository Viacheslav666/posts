package ru.posts.scheduler.posts;

import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.vkqueue.VkGrabberQueueConfig;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

/** Archives scheduled tasks whose {@code delete_task_at} is due and cancels pending publications. */
@Service
public class PostDeleteTaskAtCleanupService {

    private static final Logger log = LoggerFactory.getLogger(PostDeleteTaskAtCleanupService.class);

    private final PostRepository postRepository;
    private final PublicationRepository publicationRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private VkGrabberQueueJdbc vkGrabberQueueJdbc;

    public PostDeleteTaskAtCleanupService(PostRepository postRepository, PublicationRepository publicationRepository) {
        this.postRepository = postRepository;
        this.publicationRepository = publicationRepository;
    }

    @Transactional
    public int archiveDue(Instant now) {
        Instant cutoff = now == null ? Instant.now() : now;
        List<PostEntity> due = postRepository.findDueDeleteTaskAt(cutoff);
        int archived = 0;
        for (PostEntity post : due) {
            if (post.getDeletedAt() != null || post.getDeleteTaskAt() == null) {
                continue;
            }
            if (post.getDeleteTaskAt().isAfter(cutoff)) {
                continue;
            }
            cancelPendingPublications(post);
            post.setDeletedAt(cutoff);
            post.setStatus("archived");
            post.setUpdatedAt(cutoff);
            postRepository.save(post);
            archived += 1;
        }
        if (archived > 0) {
            log.info("Archived {} scheduled tasks past delete_task_at", archived);
        }
        return archived;
    }

    private void cancelPendingPublications(PostEntity post) {
        List<PublicationEntity> pubs =
                publicationRepository.findByPostIdAndWorkspaceId(post.getId(), post.getWorkspaceId());
        for (PublicationEntity pub : pubs) {
            String state = pub.getState();
            if ("pending".equals(state)
                    || "queued".equals(state)
                    || "failed_retryable".equals(state)
                    || "waiting_for_channel".equals(state)
                    || "waiting_permissions".equals(state)) {
                if (vkGrabberQueueJdbc != null) {
                    vkGrabberQueueJdbc.cancelReservation(
                            pub.getId(),
                            pub.getRunAt(),
                            Instant.now(),
                            VkGrabberQueueConfig.isGrabberSource(post.getSourceType()));
                } else {
                    pub.setState("cancelled");
                    publicationRepository.save(pub);
                }
            }
        }
    }
}
