package ru.posts.scheduler.posts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PublicationRepository;

@ExtendWith(MockitoExtension.class)
class PostDeleteTaskAtCleanupServiceTest {

    @Mock
    private PostRepository postRepository;

    @Mock
    private PublicationRepository publicationRepository;

    private PostDeleteTaskAtCleanupService service;

    @BeforeEach
    void setUp() {
        service = new PostDeleteTaskAtCleanupService(postRepository, publicationRepository);
    }

    @Test
    void archivesDueScheduledTaskAndCancelsPendingPublication() {
        Instant now = Instant.parse("2026-12-25T12:00:00Z");
        PostEntity post = scheduledPost(now.minusSeconds(60));
        PublicationEntity pending = publication(post, "pending");
        PublicationEntity succeeded = publication(post, "succeeded");

        when(postRepository.findDueDeleteTaskAt(now)).thenReturn(List.of(post));
        when(publicationRepository.findByPostIdAndWorkspaceId(post.getId(), post.getWorkspaceId()))
                .thenReturn(List.of(pending, succeeded));

        int archived = service.archiveDue(now);

        assertThat(archived).isEqualTo(1);
        assertThat(post.getStatus()).isEqualTo("archived");
        assertThat(post.getDeletedAt()).isEqualTo(now);
        assertThat(pending.getState()).isEqualTo("cancelled");
        assertThat(succeeded.getState()).isEqualTo("succeeded");
        verify(postRepository).save(post);
        verify(publicationRepository).save(pending);
        verify(publicationRepository, never()).save(succeeded);
    }

    @Test
    void skipsPostsWhoseDeleteTaskAtIsStillInTheFuture() {
        Instant now = Instant.parse("2026-12-25T12:00:00Z");
        PostEntity post = scheduledPost(now.plusSeconds(3600));
        when(postRepository.findDueDeleteTaskAt(now)).thenReturn(List.of(post));

        assertThat(service.archiveDue(now)).isZero();
        verify(postRepository, never()).save(any());
        assertThat(post.getDeletedAt()).isNull();
        assertThat(post.getStatus()).isEqualTo("scheduled");
    }

    private static PostEntity scheduledPost(Instant deleteTaskAt) {
        PostEntity post = new PostEntity();
        post.setId(UUID.randomUUID());
        post.setWorkspaceId(UUID.randomUUID());
        post.setStatus("scheduled");
        post.setDeleteTaskAt(deleteTaskAt);
        return post;
    }

    private static PublicationEntity publication(PostEntity post, String state) {
        PublicationEntity publication = new PublicationEntity();
        publication.setId(UUID.randomUUID());
        publication.setWorkspaceId(post.getWorkspaceId());
        publication.setPostId(post.getId());
        publication.setState(state);
        return publication;
    }
}
