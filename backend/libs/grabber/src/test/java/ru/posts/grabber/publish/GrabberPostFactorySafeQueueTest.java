package ru.posts.grabber.publish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import ru.posts.grabber.ai.GrabberAiRewriteService;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.media.GrabberMediaResolver;
import ru.posts.grabber.notify.GrabberSettingReporter;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.GrabberItemEntity;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.entity.PostVariantEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PostVariantRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

class GrabberPostFactorySafeQueueTest {

    private PostRepository postRepository;
    private PostVariantRepository postVariantRepository;
    private PublicationRepository publicationRepository;
    private ChannelRepository channelRepository;
    private GrabberItemRepository itemRepository;
    private OutboxRepository outboxRepository;
    private GrabberMediaResolver mediaResolver;
    private GrabberAiRewriteService aiRewriteService;
    private VkGrabberQueueJdbc vkGrabberQueueJdbc;
    private GrabberPostFactory factory;

    @BeforeEach
    void setUp() {
        postRepository = mock(PostRepository.class);
        postVariantRepository = mock(PostVariantRepository.class);
        publicationRepository = mock(PublicationRepository.class);
        channelRepository = mock(ChannelRepository.class);
        itemRepository = mock(GrabberItemRepository.class);
        outboxRepository = mock(OutboxRepository.class);
        mediaResolver = mock(GrabberMediaResolver.class);
        aiRewriteService = mock(GrabberAiRewriteService.class);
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

        factory = new GrabberPostFactory(
                postRepository,
                postVariantRepository,
                publicationRepository,
                channelRepository,
                itemRepository,
                outboxRepository,
                mediaResolver,
                aiRewriteService,
                mock(GrabberSettingReporter.class),
                grabberProperties(),
                txManager);
        factory.setVkGrabberQueueJdbc(vkGrabberQueueJdbc);

        when(postRepository.save(any(PostEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(postVariantRepository.save(any(PostVariantEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(publicationRepository.save(any(PublicationEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(itemRepository.save(any(GrabberItemEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(mediaResolver.resolve(any(), any(), any(), any()))
                .thenReturn(GrabberMediaResolver.Resolution.ok(List.of(), false));
        when(channelRepository.pausedVkTargets(any(), any())).thenReturn(List.of());
        when(aiRewriteService.prepare(any(), any(), any(), any()))
                .thenReturn(GrabberAiRewriteService.Attempt.unchanged("Fresh grabber item"));
        when(publicationRepository.findGrabberItemPublications(any(), any())).thenReturn(List.of());
    }

    @Test
    void mixedModeRuleStaggersOnlyModeOffTargetsAndReservesModeOnWithRuleTtlAndNoVkPublishDate() {
        UUID wsId = UUID.randomUUID();
        UUID accOn = UUID.randomUUID();
        UUID accOff1 = UUID.randomUUID();
        UUID accOff2 = UUID.randomUUID();

        ChannelEntity chOn = vkChannel(wsId, accOn, "-101");
        ChannelEntity chOff1 = vkChannel(wsId, accOff1, "-102");
        ChannelEntity chOff2 = vkChannel(wsId, accOff2, "-103");

        when(vkGrabberQueueJdbc.isModeEnabled(accOn)).thenReturn(true);
        when(vkGrabberQueueJdbc.isModeEnabled(accOff1)).thenReturn(false);
        when(vkGrabberQueueJdbc.isModeEnabled(accOff2)).thenReturn(false);
        when(vkGrabberQueueJdbc.reserveBatch(eq(accOn), any(), any(), any(), any()))
                .thenReturn(new VkGrabberQueueJdbc.ReservationResult(true, List.of()));

        AutomationRuleEntity rule = new AutomationRuleEntity();
        rule.setId(UUID.randomUUID());
        rule.setWorkspaceId(wsId);
        rule.setProjectId(UUID.randomUUID());
        rule.setCreatedBy(UUID.randomUUID());
        rule.setType("grabber");
        rule.setTargetChannelId(chOn.getId());
        rule.setTargetChannelIds(List.of(chOn.getId(), chOff1.getId(), chOff2.getId()));
        Map<String, Object> schedule = new LinkedHashMap<>();
        schedule.put("publish_mode", "postponed");
        schedule.put("target_mode", "vk_postponed_post");
        schedule.put("mode", "delay");
        schedule.put("delay_minutes", 30);
        schedule.put("group_stagger_enabled", true);
        schedule.put("group_stagger_min_minutes", 10);
        schedule.put("group_stagger_max_minutes", 10);
        schedule.put("freshness_hours", 12);
        rule.setConfig(Map.of("target_mode", "vk_postponed_post", "schedule", schedule));

        GrabberItemEntity item = new GrabberItemEntity();
        item.setId(UUID.randomUUID());
        item.setRuleId(rule.getId());
        item.setWorkspaceId(wsId);
        item.setSourceNetwork("vk");
        item.setSourceId("-500");
        item.setRemotePostId("999");
        item.setContentText("Fresh grabber item");
        item.setAttachmentsJson(List.of());
        item.setStatus("pending");

        when(channelRepository.findAllById(any())).thenReturn(List.of(chOn, chOff1, chOff2));
        when(channelRepository.findByIdAndDeletedAtIsNull(chOn.getId())).thenReturn(Optional.of(chOn));
        when(channelRepository.findByIdAndDeletedAtIsNull(chOff1.getId())).thenReturn(Optional.of(chOff1));
        when(channelRepository.findByIdAndDeletedAtIsNull(chOff2.getId())).thenReturn(Optional.of(chOff2));
        when(itemRepository.findByIdForUpdate(item.getId())).thenReturn(Optional.of(item));

        List<PostVariantEntity> savedVariants = new ArrayList<>();
        when(postVariantRepository.save(any(PostVariantEntity.class))).thenAnswer(inv -> {
            PostVariantEntity v = inv.getArgument(0);
            savedVariants.add(v);
            return v;
        });

        factory.publishItem(rule, item, rule.getCreatedBy(), null, Instant.now());

        // Mode-ON account receives reserveBatch with per-rule PT12H freshness TTL; mode-OFF accounts do not.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<VkGrabberQueueJdbc.DeliveryRef>> refsCaptor = ArgumentCaptor.forClass(List.class);
        verify(vkGrabberQueueJdbc)
                .reserveBatch(eq(accOn), refsCaptor.capture(), eq(Duration.ofHours(12)), any(), any());
        assertThat(refsCaptor.getValue()).hasSize(1);
        verify(vkGrabberQueueJdbc, never()).reserveBatch(eq(accOff1), any(), any(), any(), any());
        verify(vkGrabberQueueJdbc, never()).reserveBatch(eq(accOff2), any(), any(), any(), any());

        // Mode-ON variant MUST NOT carry vkPublishDate (local waiting only); mode-OFF variants DO carry it.
        PostVariantEntity onVariant = savedVariants.stream()
                .filter(v -> v.getChannelId().equals(chOn.getId()))
                .findFirst()
                .orElseThrow();
        assertThat(onVariant.getOptions()).doesNotContainKey("vkPublishDate");

        List<PostVariantEntity> offVariants = savedVariants.stream()
                .filter(v -> !v.getChannelId().equals(chOn.getId()))
                .toList();
        assertThat(offVariants).hasSize(2);
        assertThat(offVariants).allSatisfy(v -> assertThat(v.getOptions()).containsKey("vkPublishDate"));
        long t1 = ((Number) offVariants.get(0).getOptions().get("vkPublishDate")).longValue();
        long t2 = ((Number) offVariants.get(1).getOptions().get("vkPublishDate")).longValue();
        assertThat(Math.abs(t2 - t1)).isEqualTo(600L);
    }

    private static GrabberProperties grabberProperties() {
        GrabberProperties p = new GrabberProperties();
        p.setMultiTargetEnabled(true);
        return p;
    }

    private static ChannelEntity vkChannel(UUID wsId, UUID accountId, String externalId) {
        ChannelEntity c = new ChannelEntity();
        c.setId(UUID.randomUUID());
        c.setWorkspaceId(wsId);
        c.setSocialAccountId(accountId);
        c.setNetwork("vk");
        c.setExternalId(externalId);
        c.setStatus("active");
        return c;
    }
}
