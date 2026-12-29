package ru.posts.api.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import java.util.LinkedHashMap;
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
import ru.posts.api.channel.PlanLimitService;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.idempotency.IdempotencyService;
import ru.posts.api.web.dto.ingest.IngestDtos;
import ru.posts.api.workspace.AuditRecorder;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.api.workspace.WorkspaceMembership;
import ru.posts.grabber.config.GrabberConfigSupport;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.fetch.RssFetcher;
import ru.posts.grabber.fetch.WebsiteFetcher;
import ru.posts.grabber.publish.GrabberPostFactory;
import ru.posts.grabber.read.GrabberReadGateway;
import ru.posts.grabber.ssrf.SsrfProperties;
import ru.posts.grabber.token.GrabberTokenProvider;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;
import ru.posts.persistence.repository.AutomationRuleRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.GrabberRunRepository;
import ru.posts.persistence.repository.GrabberRunSourceRepository;
import ru.posts.security.rbac.RbacRole;

@ExtendWith(MockitoExtension.class)
class IngestServiceImplPatchVersionTest {

    @Mock
    AutomationRuleRepository ruleRepository;

    @Mock
    GrabberRunRepository runRepository;

    @Mock
    GrabberRunSourceRepository runSourceRepository;

    @Mock
    GrabberItemRepository itemRepository;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    WorkspaceAccessService access;

    @Mock
    AuditRecorder auditRecorder;

    @Mock
    IdempotencyService idempotencyService;

    @Mock
    PlanLimitService planLimitService;

    @Mock
    GrabberPostFactory postFactory;

    @Mock
    RssFetcher rssFetcher;

    @Mock
    WebsiteFetcher websiteFetcher;

    @Mock
    GrabberReadGateway readGateway;

    @Mock
    GrabberTokenProvider tokenProvider;

    @Mock
    GrabberRunQueueJdbc runQueue;

    IngestServiceImpl service;
    AutomationRuleEntity rule;
    ChannelEntity channel;
    UUID userId;
    UUID workspaceId;
    UUID projectId;

    @BeforeEach
    void setUp() {
        service = new IngestServiceImpl(
                ruleRepository,
                runRepository,
                runSourceRepository,
                itemRepository,
                channelRepository,
                access,
                auditRecorder,
                idempotencyService,
                planLimitService,
                postFactory,
                rssFetcher,
                websiteFetcher,
                readGateway,
                tokenProvider,
                runQueue,
                new SsrfProperties(),
                new GrabberProperties(),
                new ru.posts.grabber.fetch.GrabberVkRateLimitPauseService());

        userId = UUID.randomUUID();
        workspaceId = UUID.randomUUID();
        projectId = UUID.randomUUID();
        UUID channelId = UUID.randomUUID();

        channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setWorkspaceId(workspaceId);
        channel.setProjectId(projectId);
        channel.setNetwork("vk");
        channel.setType("group");
        channel.setExternalId("-999");
        channel.setStatus("active");

        rule = new AutomationRuleEntity();
        rule.setId(UUID.randomUUID());
        rule.setWorkspaceId(workspaceId);
        rule.setProjectId(projectId);
        rule.setType("grabber");
        rule.setName("Grabber");
        rule.setTargetChannelId(channelId);
        rule.setStatus("active");
        rule.setCreatedBy(userId);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("source_ids", List.of("-123"));
        config.put("scan_interval_minutes", 60);
        config.put("publish_mode", "moderate");
        rule.setConfig(GrabberConfigSupport.withDefaults(config));
        rule.setConfigVersion(1);
        rule.setVersion(7);

        WorkspaceMembership membership = new WorkspaceMembership(workspaceId, userId, RbacRole.owner, Set.of());
        lenient().when(ruleRepository.findById(rule.getId())).thenReturn(Optional.of(rule));
        lenient()
                .when(access.requirePermission(workspaceId, userId, "automations.manage"))
                .thenReturn(membership);
        lenient().when(channelRepository.findAllById(any())).thenReturn(List.of(channel));
        lenient().when(ruleRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient()
                .when(itemRepository.countByRuleIdAndStatus(rule.getId(), "scheduled"))
                .thenReturn(0L);
        lenient()
                .when(itemRepository.countByRuleIdAndStatus(rule.getId(), "published"))
                .thenReturn(0L);
    }

    @Test
    void patchSucceedsWhenJpaVersionMovedButConfigVersionMatches() {
        IngestDtos.GrabberRulePatch request = new IngestDtos.GrabberRulePatch("Updated grabber", null, null, null, 1);

        IngestDtos.GrabberRule saved = service.patchRule(userId, rule.getId(), request, null);

        assertThat(saved.name()).isEqualTo("Updated grabber");
        assertThat(saved.configVersion()).isEqualTo(2);
        assertThat(rule.getVersion()).isEqualTo(7);
        assertThat(rule.getConfigVersion()).isEqualTo(2);
    }

    @Test
    void patchRejectsStaleConfigVersionEvenIfJpaVersionMatches() {
        rule.setVersion(1);
        rule.setConfigVersion(3);
        IngestDtos.GrabberRulePatch request = new IngestDtos.GrabberRulePatch("Updated grabber", null, null, null, 1);

        assertThatThrownBy(() -> service.patchRule(userId, rule.getId(), request, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo(ProblemCodes.OPTIMISTIC_LOCK_CONFLICT);
                    assertThat(api.getMessage()).isEqualTo("Rule version mismatch");
                });
        assertThat(rule.getName()).isEqualTo("Grabber");
        assertThat(rule.getConfigVersion()).isEqualTo(3);
    }

    @Test
    void patchConfigIncrementsConfigVersion() {
        IngestDtos.GrabberConfig config = new IngestDtos.GrabberConfig(
                List.of("-123"),
                null,
                null,
                null,
                60,
                IngestDtos.PublishMode.moderate,
                IngestDtos.TargetMode.wall_now,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        IngestDtos.GrabberRulePatch request = new IngestDtos.GrabberRulePatch(null, null, null, config, 1);

        IngestDtos.GrabberRule saved = service.patchRule(userId, rule.getId(), request, null);

        assertThat(saved.configVersion()).isEqualTo(2);
        assertThat(rule.getConfigVersion()).isEqualTo(2);
    }

    @Test
    void ruleResponseIncludesSafeSchedulePauseSeparately() {
        var safe = org.mockito.Mockito.mock(ru.posts.grabber.schedule.SafeAutoScheduleService.class);
        service.setSafeAutoSchedule(safe);
        java.time.Instant until = java.time.Instant.now().plusSeconds(86400);
        String reason = "Приостановлено из-за ошибки VK API #29 «Rate limit reached» до 30.12.2026 11:59";
        org.mockito.Mockito.when(safe.activePause(org.mockito.ArgumentMatchers.eq(rule), any()))
                .thenReturn(new ru.posts.grabber.schedule.SafeAutoScheduleService.Pause(until, reason));

        IngestDtos.GrabberRule dto = service.getRule(userId, rule.getId());

        assertThat(dto.safeSchedulePausedUntil()).isEqualTo(until);
        assertThat(dto.safeSchedulePauseReason()).isEqualTo(reason);
        assertThat(dto.rateLimitPausedUntil()).isNull();

        org.mockito.Mockito.when(safe.activePause(org.mockito.ArgumentMatchers.eq(rule), any()))
                .thenReturn(null);
        IngestDtos.GrabberRule cleared = service.getRule(userId, rule.getId());
        assertThat(cleared.safeSchedulePausedUntil()).isNull();
        assertThat(cleared.safeSchedulePauseReason()).isNull();
    }
}
