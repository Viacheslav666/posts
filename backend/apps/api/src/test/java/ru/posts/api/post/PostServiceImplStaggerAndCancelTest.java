package ru.posts.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import ru.posts.api.auth.ClientRequestContext;
import ru.posts.api.channel.ChannelServiceImpl;
import ru.posts.api.channel.NetworkCapabilitiesService;
import ru.posts.api.channel.PlanLimitService;
import ru.posts.api.idempotency.IdempotencyService;
import ru.posts.api.ord.OrdService;
import ru.posts.api.web.dto.post.PostDtos;
import ru.posts.api.workspace.AuditRecorder;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.ord.reporting.impressions.OrdImpressionsSnapshotService;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.entity.PostVariantEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.MediaAssetRepository;
import ru.posts.persistence.repository.OrdConnectionRepository;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PostVariantRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

class PostServiceImplStaggerAndCancelTest {

    private PostRepository postRepository;
    private PostVariantRepository postVariantRepository;
    private PublicationRepository publicationRepository;
    private ChannelRepository channelRepository;
    private OutboxRepository outboxRepository;
    private WorkspaceAccessService access;
    private AuditRecorder auditRecorder;
    private PlanLimitService planLimitService;
    private VkGrabberQueueJdbc vkGrabberQueueJdbc;
    private PostServiceImpl service;

    @BeforeEach
    void setUp() {
        postRepository = mock(PostRepository.class);
        postVariantRepository = mock(PostVariantRepository.class);
        publicationRepository = mock(PublicationRepository.class);
        channelRepository = mock(ChannelRepository.class);
        outboxRepository = mock(OutboxRepository.class);
        access = mock(WorkspaceAccessService.class);
        auditRecorder = mock(AuditRecorder.class);
        planLimitService = mock(PlanLimitService.class);
        vkGrabberQueueJdbc = mock(VkGrabberQueueJdbc.class);

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        };

        service = new PostServiceImpl(
                postRepository,
                postVariantRepository,
                publicationRepository,
                channelRepository,
                mock(MediaAssetRepository.class),
                outboxRepository,
                access,
                auditRecorder,
                mock(IdempotencyService.class),
                planLimitService,
                mock(NetworkCapabilitiesService.class),
                mock(OrdConnectionRepository.class),
                mock(OrdService.class),
                new ObjectMapper(),
                txManager,
                mock(ChannelServiceImpl.class),
                mock(OrdImpressionsSnapshotService.class));
        service.setVkGrabberQueueJdbc(vkGrabberQueueJdbc);
    }

    @Test
    void duplicateTurnsGrabberPostIntoManual() {
        UUID wsId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        PostEntity source = new PostEntity();
        source.setId(UUID.randomUUID());
        source.setWorkspaceId(wsId);
        source.setProjectId(UUID.randomUUID());
        source.setAuthorId(userId);
        source.setTitle("Grabber post");
        source.setSourceType("grabber");
        source.setContentKind("post");
        source.setBaseContent(Map.of("text", "hi"));

        List<PostEntity> saved = new ArrayList<>();
        when(postRepository.findByIdAndDeletedAtIsNull(source.getId())).thenReturn(Optional.of(source));
        when(postVariantRepository.findByPostId(source.getId())).thenReturn(List.of());
        when(postRepository.save(any(PostEntity.class))).thenAnswer(inv -> {
            PostEntity e = inv.getArgument(0);
            saved.add(e);
            return e;
        });

        service.duplicate(userId, source.getId(), new ClientRequestContext("127.0.0.1", "ua"));

        assertThat(saved).hasSize(1);
        assertThat(saved.getFirst().getSourceType()).isEqualTo("manual");
    }

    @Test
    void splitStaggeredGroupsInheritsGrabberSourceTypeOnSiblingCopies() {
        UUID wsId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        PostEntity source = new PostEntity();
        source.setId(UUID.randomUUID());
        source.setWorkspaceId(wsId);
        source.setProjectId(UUID.randomUUID());
        source.setAuthorId(userId);
        source.setTitle("Grabber multi-group");
        source.setSourceType("grabber");
        source.setContentKind("post");
        source.setStatus("draft");
        source.setBaseContent(Map.of("text", "hi"));
        source.setSourceRef(Map.of(
                "ruleId",
                UUID.randomUUID().toString(),
                "itemId",
                UUID.randomUUID().toString()));

        PostVariantEntity v1 = new PostVariantEntity();
        v1.setId(UUID.randomUUID());
        v1.setPostId(source.getId());
        v1.setChannelId(UUID.randomUUID());
        v1.setNetwork("vk");
        PostVariantEntity v2 = new PostVariantEntity();
        v2.setId(UUID.randomUUID());
        v2.setPostId(source.getId());
        v2.setChannelId(UUID.randomUUID());
        v2.setNetwork("vk");

        List<PostEntity> savedPosts = new ArrayList<>();
        when(access.requirePermission(eq(wsId), eq(userId), any()))
                .thenReturn(new ru.posts.api.workspace.WorkspaceMembership(
                        wsId, userId, ru.posts.security.rbac.RbacRole.owner, java.util.Set.of()));
        when(postRepository.findByIdAndDeletedAtIsNull(source.getId())).thenReturn(Optional.of(source));
        when(postVariantRepository.findByPostId(source.getId())).thenReturn(List.of(v1, v2));
        when(postRepository.saveAndFlush(any(PostEntity.class))).thenAnswer(inv -> {
            PostEntity e = inv.getArgument(0);
            savedPosts.add(e);
            return e;
        });
        when(publicationRepository.findByPostIdAndWorkspaceId(any(), eq(wsId))).thenReturn(List.of());
        when(postRepository.save(any(PostEntity.class))).thenAnswer(inv -> {
            PostEntity e = inv.getArgument(0);
            savedPosts.add(e);
            return e;
        });
        when(postVariantRepository.save(any(PostVariantEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(publicationRepository.save(any(PublicationEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        service.schedule(
                userId,
                source.getId(),
                new PostDtos.SchedulePostRequest(Instant.now().plusSeconds(3600), null, "Europe/Samara", 0),
                new ClientRequestContext("127.0.0.1", "ua"));

        // Sibling copy created by splitStaggeredGroups must preserve source_type='grabber'
        List<PostEntity> siblings = savedPosts.stream()
                .filter(p -> !p.getId().equals(source.getId()))
                .toList();
        assertThat(siblings).isNotEmpty();
        assertThat(siblings).allSatisfy(s -> assertThat(s.getSourceType()).isEqualTo("grabber"));
        // ... and the grabber rule reference, so per-rule freshness TTL still applies to copies.
        assertThat(siblings).allSatisfy(s -> assertThat(s.getSourceRef()).isEqualTo(source.getSourceRef()));
        assertThat(siblings).allSatisfy(s -> assertThat(s.getSourceRef()).isNotSameAs(source.getSourceRef()));
    }

    @Test
    void cancelReleasesSafeQueueReservationWithSoftHideForGrabberOnly() {
        UUID wsId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        PostEntity grabberPost = new PostEntity();
        grabberPost.setId(UUID.randomUUID());
        grabberPost.setWorkspaceId(wsId);
        grabberPost.setProjectId(UUID.randomUUID());
        grabberPost.setStatus("scheduled");
        grabberPost.setSourceType("grabber");

        PublicationEntity pub = new PublicationEntity();
        pub.setId(UUID.randomUUID());
        pub.setWorkspaceId(wsId);
        pub.setPostId(grabberPost.getId());
        pub.setRunAt(Instant.parse("2026-12-31T15:00:00Z"));
        pub.setState("pending");

        when(postRepository.findByIdAndDeletedAtIsNull(grabberPost.getId())).thenReturn(Optional.of(grabberPost));
        when(postRepository.findById(grabberPost.getId())).thenReturn(Optional.of(grabberPost));
        when(postVariantRepository.findByPostId(grabberPost.getId())).thenReturn(List.of());
        when(publicationRepository.findByPostIdAndWorkspaceId(grabberPost.getId(), wsId))
                .thenReturn(List.of(pub));
        when(postRepository.save(any(PostEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(postRepository.saveAndFlush(any(PostEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        service.pause(
                userId,
                grabberPost.getId(),
                new PostDtos.PostActionRequest(0),
                new ClientRequestContext("127.0.0.1", "ua"));

        verify(vkGrabberQueueJdbc).releaseReservationOnCancel(eq(pub.getId()), eq(pub.getRunAt()), any(Instant.class));
        assertThat(pub.getState()).isEqualTo("cancelled");
        assertThat(pub.getSafeQueueVersion()).isEqualTo(1L);
        assertThat(pub.getSafeQueueExpiredHiddenAt()).isNotNull();
    }
}
