package ru.posts.api.crosspost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import ru.posts.api.admin.FeatureFlagResolver;
import ru.posts.api.channel.PlanLimitService;
import ru.posts.api.error.ApiException;
import ru.posts.api.web.dto.crosspost.CrosspostDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.api.workspace.WorkspaceMembership;
import ru.posts.common.uuid.UuidV7;
import ru.posts.crosspost.process.CrosspostItemProcessor;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.CrosspostRuleTargetEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.CrosspostItemRepository;
import ru.posts.persistence.repository.CrosspostRuleRepository;
import ru.posts.persistence.repository.CrosspostRuleTargetRepository;
import ru.posts.security.rbac.RbacRole;
import ru.posts.social.inbound.subscription.EventSubscriptionService;

@ExtendWith(MockitoExtension.class)
class CrosspostServiceTargetsTest {

    @Mock
    CrosspostRuleRepository ruleRepository;

    @Mock
    CrosspostRuleTargetRepository targetRepository;

    @Mock
    CrosspostItemRepository itemRepository;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    WorkspaceAccessService access;

    @Mock
    PlanLimitService planLimitService;

    @Mock
    FeatureFlagResolver featureFlagResolver;

    @Mock
    EventSubscriptionService subscriptionService;

    @Mock
    CrosspostItemProcessor itemProcessor;

    CrosspostServiceImpl service;
    UUID workspaceId;
    UUID userId;
    UUID projectId;
    ChannelEntity source;
    ChannelEntity telegram;
    ChannelEntity max;

    @BeforeEach
    void setUp() {
        service = new CrosspostServiceImpl(
                ruleRepository,
                targetRepository,
                itemRepository,
                channelRepository,
                access,
                planLimitService,
                featureFlagResolver,
                subscriptionService,
                itemProcessor);
        workspaceId = UuidV7.generate();
        userId = UuidV7.generate();
        projectId = UuidV7.generate();
        source = channel("vk");
        telegram = channel("tg");
        max = channel("max");
    }

    @Test
    void createStoresSeveralDestinationChannels() {
        stubManageAccess();
        stubChannel(source);
        stubChannel(telegram);
        stubChannel(max);
        when(ruleRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        List<CrosspostRuleTargetEntity> stored = new ArrayList<>();
        when(targetRepository.save(any())).thenAnswer(invocation -> {
            CrosspostRuleTargetEntity row = invocation.getArgument(0);
            stored.add(row);
            return row;
        });
        when(targetRepository.findByRuleIdOrderByCreatedAtAsc(any())).thenAnswer(invocation -> List.copyOf(stored));
        when(ruleRepository.findByWorkspaceIdAndProjectIdOrderByCreatedAtDesc(workspaceId, projectId))
                .thenReturn(List.of());

        CrosspostDtos.Rule created = service.createRule(
                userId,
                workspaceId,
                projectId,
                new CrosspostDtos.RuleCreate(
                        "VK to TG and Max",
                        source.getId(),
                        Map.of(),
                        List.of(
                                new CrosspostDtos.TargetRequest(telegram.getId(), Map.of()),
                                new CrosspostDtos.TargetRequest(max.getId(), Map.of())),
                        false),
                null,
                null);

        assertThat(created.targets())
                .extracting(CrosspostDtos.Target::targetChannelId)
                .containsExactly(telegram.getId(), max.getId());
    }

    @Test
    void createRejectsDuplicateDestinationChannels() {
        stubManageAccess();
        stubChannel(source);
        stubChannel(telegram);
        when(ruleRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        CrosspostDtos.RuleCreate request = new CrosspostDtos.RuleCreate(
                "Dup",
                source.getId(),
                Map.of(),
                List.of(
                        new CrosspostDtos.TargetRequest(telegram.getId(), Map.of()),
                        new CrosspostDtos.TargetRequest(telegram.getId(), Map.of())),
                false);

        assertThatThrownBy(() -> service.createRule(userId, workspaceId, projectId, request, null, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    private void stubManageAccess() {
        when(access.requirePermission(workspaceId, userId, "automations.manage"))
                .thenReturn(new WorkspaceMembership(workspaceId, userId, RbacRole.owner, Set.of()));
        when(featureFlagResolver.resolveForWorkspace(workspaceId)).thenReturn(Map.of("automation.crosspost", true));
    }

    private void stubChannel(ChannelEntity channel) {
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
    }

    private ChannelEntity channel(String network) {
        ChannelEntity entity = new ChannelEntity();
        entity.setId(UuidV7.generate());
        entity.setWorkspaceId(workspaceId);
        entity.setNetwork(network);
        return entity;
    }
}
