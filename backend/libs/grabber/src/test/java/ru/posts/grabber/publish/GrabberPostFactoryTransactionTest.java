package ru.posts.grabber.publish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.posts.grabber.ai.GrabberAiRewriteService;
import ru.posts.grabber.config.GrabberConfigSupport;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.media.GrabberMediaResolver;
import ru.posts.grabber.notify.GrabberSettingReporter;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.GrabberItemEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PostVariantRepository;
import ru.posts.persistence.repository.PublicationRepository;

@ExtendWith(MockitoExtension.class)
class GrabberPostFactoryTransactionTest {

    @Mock
    PostRepository postRepository;

    @Mock
    PostVariantRepository postVariantRepository;

    @Mock
    PublicationRepository publicationRepository;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    GrabberItemRepository itemRepository;

    @Mock
    OutboxRepository outboxRepository;

    @Mock
    GrabberMediaResolver mediaResolver;

    @Mock
    GrabberAiRewriteService aiRewriteService;

    @Mock
    GrabberSettingReporter settingReporter;

    private final GrabberProperties grabberProperties = new GrabberProperties();
    private GrabberPostFactory factory;
    private ChannelEntity channel;
    private AutomationRuleEntity rule;
    private final GrabberItemEntity row = new GrabberItemEntity();

    @BeforeEach
    void setUp() {
        factory = new GrabberPostFactory(
                postRepository,
                postVariantRepository,
                publicationRepository,
                channelRepository,
                itemRepository,
                outboxRepository,
                mediaResolver,
                aiRewriteService,
                settingReporter,
                grabberProperties,
                new FlaggingTransactionManager());
        channel = new ChannelEntity();
        channel.setId(UUID.randomUUID());
        channel.setNetwork("vk");
        channel.setExternalId("-999");
        channel.setStatus("active");
        rule = new AutomationRuleEntity();
        rule.setId(UUID.randomUUID());
        rule.setWorkspaceId(UUID.randomUUID());
        channel.setWorkspaceId(rule.getWorkspaceId());
        rule.setProjectId(UUID.randomUUID());
        rule.setCreatedBy(UUID.randomUUID());
        rule.setTargetChannelId(channel.getId());
        rule.setType("grabber");
        rule.setConfig(GrabberConfigSupport.withDefaults(java.util.Map.of(
                "schedule", java.util.Map.of("group_stagger_min_minutes", 0, "group_stagger_max_minutes", 0))));
        row.setId(UUID.randomUUID());
        row.setContentText("hello");
        row.setAttachmentsJson(List.of());
        org.mockito.Mockito.lenient()
                .when(aiRewriteService.prepare(any(), any(), any(), any()))
                .thenReturn(GrabberAiRewriteService.Attempt.unchanged("hello"));
        org.mockito.Mockito.lenient()
                .when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId()))
                .thenReturn(Optional.of(channel));
        when(itemRepository.findByIdForUpdate(row.getId())).thenAnswer(invocation -> Optional.of(row));
        when(itemRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(postRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(postVariantRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(publicationRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(publicationRepository.findGrabberItemPublications(any(), any())).thenReturn(List.of());
        when(outboxRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void mediaResolveRunsOutsideATransaction() {
        AtomicBoolean activeDuringResolve = new AtomicBoolean(true);
        when(mediaResolver.resolve(any(), any(), any(), any())).thenAnswer(invocation -> {
            activeDuringResolve.set(TransactionSynchronizationManager.isActualTransactionActive());
            return GrabberMediaResolver.Resolution.ok(List.of("photo-1_2"), false);
        });

        GrabberPostFactory.PublishResult result =
                factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, Instant.now());

        assertThat(activeDuringResolve).isFalse();
        assertThat(result.postId()).isNotNull();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
    }

    @Test
    void secondRetrySeesLockedPostAndDoesNotCreateAnother() {
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of(), false));

        GrabberPostFactory.PublishResult first = factory.publishItem(
                rule, detachedItem(), rule.getCreatedBy(), null, Instant.parse("2026-11-23T12:00:00Z"));
        GrabberPostFactory.PublishResult second = factory.publishItem(
                rule, detachedItem(), rule.getCreatedBy(), null, Instant.parse("2026-11-23T12:00:05Z"));

        assertThat(first.alreadyPublished()).isFalse();
        assertThat(second.alreadyPublished()).isTrue();
        assertThat(second.postId()).isEqualTo(first.postId());
        verify(postRepository, times(1)).save(any());
    }

    @Test
    void createsOnePostAndThirtyDistinctPublicationsEvenAfterAnApprovalRetry() {
        grabberProperties.setMultiTargetEnabled(true);
        var targets = new java.util.ArrayList<ChannelEntity>();
        for (int i = 0; i < 30; i++) {
            ChannelEntity target = new ChannelEntity();
            target.setId(UUID.randomUUID());
            target.setWorkspaceId(rule.getWorkspaceId());
            target.setNetwork("vk");
            target.setStatus(i < 28 ? "active" : "reauth_required");
            targets.add(target);
        }
        var ids = targets.stream().map(ChannelEntity::getId).toList();
        rule.setTargetChannelIds(ids);
        row.setTargetChannelIds(ids);
        when(channelRepository.findAllById(ids)).thenReturn(targets);
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of(), false));
        var first = factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, Instant.now());
        var retry = factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, Instant.now());
        assertThat(retry.postId()).isEqualTo(first.postId());
        assertThat(first.publicationIds()).hasSize(30).doesNotHaveDuplicates();
        verify(postRepository).save(any());
        verify(postVariantRepository, times(30)).save(any());
        var captor = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PublicationEntity.class);
        verify(publicationRepository, times(30)).save(captor.capture());
        assertThat(captor.getAllValues())
                .filteredOn(pub -> "failed_permanent".equals(pub.getState()))
                .hasSize(2);
        assertThat(captor.getAllValues())
                .extracting(pub -> pub.getIdempotencyKey())
                .doesNotHaveDuplicates();
    }

    @Test
    void multiGroupStaggerCreatesOneScheduledPostPerGroup() {
        grabberProperties.setMultiTargetEnabled(true);
        factory.setStaggerRandom(new java.util.Random(5));
        rule.setConfig(GrabberConfigSupport.withDefaults(java.util.Map.of()));
        var second = new ChannelEntity();
        second.setId(UUID.randomUUID());
        second.setWorkspaceId(rule.getWorkspaceId());
        second.setNetwork("vk");
        second.setStatus("active");
        var third = new ChannelEntity();
        third.setId(UUID.randomUUID());
        third.setWorkspaceId(rule.getWorkspaceId());
        third.setNetwork("vk");
        third.setStatus("active");
        var ids = List.of(channel.getId(), second.getId(), third.getId());
        rule.setTargetChannelIds(ids);
        row.setTargetChannelIds(ids);
        when(channelRepository.findAllById(ids)).thenReturn(List.of(channel, second, third));
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of(), false));

        Instant base = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, base);

        var posts = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PostEntity.class);
        verify(postRepository, times(3)).save(posts.capture());
        var publications = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PublicationEntity.class);
        verify(publicationRepository, times(3)).save(publications.capture());
        var times = posts.getAllValues().stream()
                .map(post -> post.getScheduledAt())
                .sorted()
                .toList();
        assertThat(times.getFirst()).isEqualTo(base);
        for (int i = 1; i < times.size(); i++) {
            long gap =
                    java.time.Duration.between(times.get(i - 1), times.get(i)).toMinutes();
            assertThat(gap).isBetween(3L, 5L);
        }
        assertThat(publications.getAllValues())
                .extracting(pub -> pub.getRunAt())
                .containsExactlyInAnyOrderElementsOf(times);
        assertThat(row.getPublicationIds()).hasSize(3);
    }

    @Test
    void singleGroupKeepsOnePostAtTheBaseTime() {
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of(), false));
        Instant base = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, base);
        var posts = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PostEntity.class);
        verify(postRepository).save(posts.capture());
        assertThat(posts.getValue().getScheduledAt()).isEqualTo(base);
    }

    @Test
    void singleLegacyPausedTargetWaitsWithoutFailingTheItem() {
        channel.setStatus("no_permissions");
        channel.setStatusReason(ru.posts.persistence.jdbc.VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REFRESH_REASON);
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of(), false));
        factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, Instant.now());
        var pubs = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PublicationEntity.class);
        verify(publicationRepository).save(pubs.capture());
        assertThat(pubs.getValue().getState()).isEqualTo("waiting_permissions");
    }

    @Test
    void accountPauseKeepsPhotoEvenWhenTheGroupIsActive() {
        when(channelRepository.pausedVkTargets(any(), any())).thenReturn(List.of(channel.getId()));
        when(mediaResolver.resolveWhilePaused(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of("photo1_2"), false));
        factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, Instant.now());
        var pub = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PublicationEntity.class);
        verify(publicationRepository).save(pub.capture());
        assertThat(pub.getValue().getState()).isEqualTo("waiting_permissions");
        var variant = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PostVariantEntity.class);
        verify(postVariantRepository).save(variant.capture());
        assertThat(variant.getValue().getContent()).containsEntry("stringAttachments", List.of("photo1_2"));
    }

    @Test
    void accountPauseRetainsPreparedPhotoAndOtherRecipientRemainsPending() {
        grabberProperties.setMultiTargetEnabled(true);
        var second = new ChannelEntity();
        second.setId(UUID.randomUUID());
        second.setWorkspaceId(rule.getWorkspaceId());
        second.setNetwork("vk");
        second.setStatus("no_permissions");
        second.setStatusReason(ru.posts.persistence.jdbc.VkAccountIncidentJdbc.WALL_SCOPE_MISSING_REASON);
        var ids = List.of(channel.getId(), second.getId());
        rule.setTargetChannelIds(ids);
        row.setTargetChannelIds(ids);
        when(channelRepository.findAllById(ids)).thenReturn(List.of(channel, second));
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of("photo1_2"), false));
        factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, Instant.now());
        var pubs = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PublicationEntity.class);
        verify(publicationRepository, times(2)).save(pubs.capture());
        assertThat(pubs.getAllValues().getFirst().getState()).isEqualTo("pending");
        assertThat(pubs.getAllValues().getLast().getState()).isEqualTo("waiting_permissions");
        assertThat(pubs.getAllValues().getLast().getErrorCode()).isEqualTo("missing_required_scopes");
        var variants = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PostVariantEntity.class);
        verify(postVariantRepository, times(2)).save(variants.capture());
        assertThat(variants.getAllValues().getLast().getContent())
                .containsEntry("stringAttachments", List.of("photo1_2"));
    }

    @Test
    void incompleteMediaCannotBeRetriedAsPlainText() {
        grabberProperties.setMultiTargetEnabled(true);
        var second = new ChannelEntity();
        second.setId(UUID.randomUUID());
        second.setWorkspaceId(rule.getWorkspaceId());
        second.setNetwork("vk");
        second.setStatus("active");
        var ids = List.of(channel.getId(), second.getId());
        rule.setTargetChannelIds(ids);
        row.setTargetChannelIds(ids);
        when(channelRepository.findAllById(ids)).thenReturn(List.of(channel, second));
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of("photo1_2"), false))
                .thenReturn(GrabberMediaResolver.Resolution.failed("video_reupload_failed", "15", "denied"));
        factory.publishItem(rule, detachedItem(), rule.getCreatedBy(), null, Instant.now());
        var captor = org.mockito.ArgumentCaptor.forClass(ru.posts.persistence.entity.PublicationEntity.class);
        verify(publicationRepository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues().getFirst().getState()).isEqualTo("pending");
        var failed = captor.getAllValues().getLast();
        assertThat(failed.getState()).isEqualTo("failed_permanent");
        assertThat(failed.getMeta()).containsEntry("grabber_media_incomplete", true);
        assertThat(failed.getErrorCode()).isEqualTo("grabber_media_incomplete");
    }

    private GrabberItemEntity detachedItem() {
        GrabberItemEntity item = new GrabberItemEntity();
        item.setId(row.getId());
        item.setContentText("hello");
        item.setAttachmentsJson(List.of());
        return item;
    }

    /** Marks the synchronization flag the way a real transaction manager does, without a database. */
    private static final class FlaggingTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }

        @Override
        public void rollback(TransactionStatus status) {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
