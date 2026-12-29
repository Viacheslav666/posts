package ru.posts.api.ingest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.auth.ClientRequestContext;
import ru.posts.api.channel.PlanLimitService;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.idempotency.IdempotencyService;
import ru.posts.api.web.dto.common.CursorPage;
import ru.posts.api.web.dto.ingest.IngestDtos;
import ru.posts.api.web.support.CursorPages;
import ru.posts.api.workspace.AuditRecorder;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.api.workspace.WorkspaceMembership;
import ru.posts.common.uuid.UuidV7;
import ru.posts.grabber.config.GrabberConfigSupport;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.config.SourceIdNormalizer;
import ru.posts.grabber.export.GrabberHistoryExporter;
import ru.posts.grabber.fetch.RssFetcher;
import ru.posts.grabber.fetch.SourceCandidate;
import ru.posts.grabber.fetch.WebsiteFetcher;
import ru.posts.grabber.hash.ContentHasher;
import ru.posts.grabber.log.GrabberLogRedactor;
import ru.posts.grabber.media.UserAttachmentsSpec;
import ru.posts.grabber.publish.GrabberChannelAccess;
import ru.posts.grabber.publish.GrabberPostFactory;
import ru.posts.grabber.read.GrabberReadException;
import ru.posts.grabber.read.GrabberReadGateway;
import ru.posts.grabber.ssrf.SsrfBlockedException;
import ru.posts.grabber.ssrf.SsrfGuard;
import ru.posts.grabber.ssrf.SsrfProperties;
import ru.posts.grabber.target.GrabberModeRestrictions;
import ru.posts.grabber.target.GrabberPublishSchedule;
import ru.posts.grabber.target.GrabberTargetGuard;
import ru.posts.grabber.token.GrabberTokenProvider;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.GrabberItemEntity;
import ru.posts.persistence.entity.GrabberRunEntity;
import ru.posts.persistence.entity.GrabberRunSourceEntity;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;
import ru.posts.persistence.repository.AutomationRuleRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.GrabberRunRepository;
import ru.posts.persistence.repository.GrabberRunSourceRepository;

@Service
@Profile("!openapi")
@Transactional
public class IngestServiceImpl implements IngestService {

    private static final Logger log = LoggerFactory.getLogger(IngestServiceImpl.class);

    static final String IDEMPOTENCY_SCOPE_RULE = "POST /api/v1/ingest/rules";
    static final String IDEMPOTENCY_SCOPE_RUN = "POST /api/v1/ingest/rules/runs";
    static final String IDEMPOTENCY_SCOPE_APPROVE = "POST /api/v1/ingest/items/approve";

    private final AutomationRuleRepository ruleRepository;
    private final GrabberRunRepository runRepository;
    private final GrabberRunSourceRepository runSourceRepository;
    private final GrabberItemRepository itemRepository;
    private final ChannelRepository channelRepository;
    private final WorkspaceAccessService access;
    private final AuditRecorder auditRecorder;
    private final IdempotencyService idempotencyService;
    private final PlanLimitService planLimitService;
    private final GrabberPostFactory postFactory;
    private final RssFetcher rssFetcher;
    private final WebsiteFetcher websiteFetcher;
    private final GrabberReadGateway readGateway;
    private final GrabberTokenProvider tokenProvider;
    private final GrabberRunQueueJdbc runQueue;
    private final SsrfProperties ssrfProperties;
    private final GrabberProperties grabberProperties;
    private final ru.posts.grabber.fetch.GrabberVkRateLimitPauseService rateLimitPause;

    public IngestServiceImpl(
            AutomationRuleRepository ruleRepository,
            GrabberRunRepository runRepository,
            GrabberRunSourceRepository runSourceRepository,
            GrabberItemRepository itemRepository,
            ChannelRepository channelRepository,
            WorkspaceAccessService access,
            AuditRecorder auditRecorder,
            IdempotencyService idempotencyService,
            PlanLimitService planLimitService,
            GrabberPostFactory postFactory,
            RssFetcher rssFetcher,
            WebsiteFetcher websiteFetcher,
            GrabberReadGateway readGateway,
            GrabberTokenProvider tokenProvider,
            GrabberRunQueueJdbc runQueue,
            SsrfProperties ssrfProperties,
            GrabberProperties grabberProperties,
            ru.posts.grabber.fetch.GrabberVkRateLimitPauseService rateLimitPause) {
        this.ruleRepository = ruleRepository;
        this.runRepository = runRepository;
        this.runSourceRepository = runSourceRepository;
        this.itemRepository = itemRepository;
        this.channelRepository = channelRepository;
        this.access = access;
        this.auditRecorder = auditRecorder;
        this.idempotencyService = idempotencyService;
        this.planLimitService = planLimitService;
        this.postFactory = postFactory;
        this.rssFetcher = rssFetcher;
        this.websiteFetcher = websiteFetcher;
        this.readGateway = readGateway;
        this.tokenProvider = tokenProvider;
        this.runQueue = runQueue;
        this.ssrfProperties = ssrfProperties;
        this.grabberProperties = grabberProperties;
        this.rateLimitPause = rateLimitPause;
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage.GrabberRulePage listRules(
            UUID userId, UUID workspaceId, UUID projectId, IngestDtos.RuleType type, CursorPage.Params page) {
        WorkspaceMembership membership = access.requirePermission(workspaceId, userId, "automations.view");
        access.requireVisibleProject(membership, projectId);
        List<AutomationRuleEntity> found = type == null
                ? ruleRepository.findByWorkspaceIdAndProjectIdOrderByCreatedAtDesc(workspaceId, projectId)
                : ruleRepository.findByWorkspaceIdAndProjectIdAndTypeInOrderByCreatedAtDesc(
                        workspaceId, projectId, List.of(type.name()));
        int limit = page == null ? 20 : page.limitOrDefault();
        String cursor = page == null ? null : page.cursor();
        CursorPages.Slice<AutomationRuleEntity> slice =
                CursorPages.slice(found, cursor, limit, AutomationRuleEntity::getId);
        List<IngestDtos.GrabberRule> items =
                slice.items().stream().map(this::toRuleDto).toList();
        return new CursorPage.GrabberRulePage(items, slice.nextCursor(), slice.hasMore());
    }

    @Override
    public IngestDtos.GrabberRule createRule(
            UUID userId,
            UUID workspaceId,
            UUID projectId,
            IngestDtos.GrabberRuleCreate request,
            String idempotencyKey,
            ClientRequestContext ctx) {
        return idempotencyService.execute(
                userId,
                idempotencyKey,
                IDEMPOTENCY_SCOPE_RULE,
                request,
                IngestDtos.GrabberRule.class,
                () -> createRuleOnce(userId, workspaceId, projectId, request, ctx));
    }

    private IngestDtos.GrabberRule createRuleOnce(
            UUID userId,
            UUID workspaceId,
            UUID projectId,
            IngestDtos.GrabberRuleCreate request,
            ClientRequestContext ctx) {
        requireWebsiteEnabled(request.type());
        WorkspaceMembership membership = access.requirePermission(workspaceId, userId, "automations.manage");
        access.requireVisibleProject(membership, projectId);
        planLimitService.ensureCanCreateGrabberRule(workspaceId);
        List<UUID> targets = parseTargets(request.targetChannelId(), request.targetChannelIds());
        ChannelEntity channel = requireChannel(workspaceId, targets.getFirst());
        requireGrabberCommunity(request.type(), channel);
        Map<String, Object> config = buildConfigOr422(request.type(), request.config());
        validateConfig(request.type(), config);
        if (request.type() == IngestDtos.RuleType.grabber) {
            resolveCommunitySources(workspaceId, channel.getId(), config);
        }

        Instant now = Instant.now();
        AutomationRuleEntity rule = new AutomationRuleEntity();
        rule.setId(UuidV7.generate());
        rule.setWorkspaceId(workspaceId);
        rule.setProjectId(projectId);
        rule.setType(request.type().name());
        rule.setName(request.name().trim());
        rule.setTargetChannelIds(targets);
        validateTargets(rule, config);
        rule.setConfig(config);
        rule.setStatus("draft");
        rule.setCreatedBy(userId);
        rule.setCreatedAt(now);
        rule.setUpdatedAt(now);
        if (Boolean.TRUE.equals(request.userResponsibilityAccepted())) {
            rule.setUserResponsibilityAcceptedAt(now);
            rule.setUserResponsibilityAcceptedBy(userId);
        }
        ruleRepository.save(rule);

        auditRecorder.record(
                workspaceId,
                userId,
                "ingest.rule.created",
                "ingest_rule",
                rule.getId(),
                Map.of(
                        "type",
                        rule.getType(),
                        "targetChannelId",
                        channel.getId().toString()),
                ctx == null ? null : ctx.ip());

        if (Boolean.TRUE.equals(request.activate())) {
            activateInternal(rule, userId, now);
            auditRecorder.record(
                    workspaceId,
                    userId,
                    "ingest.rule.activated",
                    "ingest_rule",
                    rule.getId(),
                    Map.of("acceptedBy", userId.toString(), "via", "create"),
                    ctx == null ? null : ctx.ip());
        }
        return toRuleDto(rule);
    }

    @Override
    @Transactional(readOnly = true)
    public IngestDtos.GrabberRule getRule(UUID userId, UUID ruleId) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.view");
        access.requireVisibleProject(membership, rule.getProjectId());
        return toRuleDto(rule);
    }

    @Override
    public IngestDtos.GrabberRule patchRule(
            UUID userId, UUID ruleId, IngestDtos.GrabberRulePatch request, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        if ("archived".equals(rule.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Rule is archived");
        }
        // Compare configVersion, not JPA @Version: background grabber runs bump the row
        // version without changing user-facing rule settings.
        if (request.version() == null || request.version() != rule.getConfigVersion()) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.OPTIMISTIC_LOCK_CONFLICT, "Rule version mismatch");
        }
        if (request.name() != null) {
            rule.setName(request.name().trim());
        }
        if (rule.getTargetChannelIds().size() > 1
                && request.targetChannelIds() == null
                && request.targetChannelId() != null) {
            throw new ApiException(
                    HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Update requires the complete target list");
        }
        if (request.targetChannelIds() != null || request.targetChannelId() != null) {
            rule.setTargetChannelIds(parseTargets(request.targetChannelId(), request.targetChannelIds()));
        }
        if (request.config() != null) {
            Map<String, Object> config =
                    buildConfigOr422(IngestDtos.RuleType.valueOf(rule.getType()), request.config());
            validateConfig(IngestDtos.RuleType.valueOf(rule.getType()), config);
            if ("grabber".equals(rule.getType())) {
                resolveCommunitySources(rule.getWorkspaceId(), rule.getTargetChannelId(), config);
            }
            rule.setConfig(config);
        }
        validateTargets(rule, rule.getConfig());
        rule.setConfigVersion(rule.getConfigVersion() + 1);
        rule.setUpdatedAt(Instant.now());
        ruleRepository.save(rule);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.updated",
                "ingest_rule",
                rule.getId(),
                Map.of("version", rule.getVersion()),
                ctx == null ? null : ctx.ip());
        return toRuleDto(rule);
    }

    @Override
    public IngestDtos.GrabberRule activate(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        activateInternal(rule, userId, Instant.now());
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.activated",
                "ingest_rule",
                rule.getId(),
                Map.of("acceptedBy", userId.toString()),
                ctx == null ? null : ctx.ip());
        return toRuleDto(rule);
    }

    private void activateInternal(AutomationRuleEntity rule, UUID userId, Instant now) {
        if (rule.getUserResponsibilityAcceptedAt() == null) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ProblemCodes.INGEST_RESPONSIBILITY_REQUIRED,
                    "User responsibility checkbox is required");
        }
        if (!GrabberConfigSupport.attributionEnabled(rule.getConfig())) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ProblemCodes.INGEST_ATTRIBUTION_REQUIRED,
                    "Attribution must be enabled");
        }
        String template = GrabberConfigSupport.attributionTemplate(rule.getConfig());
        if (template == null || template.isBlank()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ProblemCodes.INGEST_ATTRIBUTION_REQUIRED,
                    "Attribution template is required");
        }
        validateTargets(rule, rule.getConfig());
        rule.setStatus("active");
        int interval = GrabberConfigSupport.scanIntervalMinutes(rule.getConfig());
        rule.setNextRunAt(now.plus(interval, ChronoUnit.MINUTES));
        rule.setUpdatedAt(now);
        if (rule.getUserResponsibilityAcceptedBy() == null) {
            rule.setUserResponsibilityAcceptedBy(userId);
            rule.setUserResponsibilityAcceptedAt(now);
        }
        ruleRepository.save(rule);
    }

    @Override
    public IngestDtos.GrabberRule pause(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        if (!"active".equals(rule.getStatus()) && !"auto_paused".equals(rule.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Only active rules can be paused");
        }
        rule.setStatus("paused");
        rule.setUpdatedAt(Instant.now());
        ruleRepository.save(rule);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.paused",
                "ingest_rule",
                rule.getId(),
                Map.of("reason", "user"),
                ctx == null ? null : ctx.ip());
        return toRuleDto(rule);
    }

    @Override
    public IngestDtos.GrabberRule resume(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        if (!"paused".equals(rule.getStatus()) && !"auto_paused".equals(rule.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Only paused rules can be resumed");
        }
        validateTargets(rule, rule.getConfig());
        Instant now = Instant.now();
        rule.setStatus("active");
        rule.setConsecutiveFailures(0);
        int interval = GrabberConfigSupport.scanIntervalMinutes(rule.getConfig());
        rule.setNextRunAt(now.plus(interval, ChronoUnit.MINUTES));
        rule.setUpdatedAt(now);
        if (rateLimitPause != null) {
            rateLimitPause.clearManual(
                    rule,
                    tokenProvider
                            .resolveVkToken(rule.getWorkspaceId(), rule.getTargetChannelId())
                            .orElse(null),
                    now);
        } else {
            rule.clearRateLimitPause();
            rule.setRateLimitConsecutiveHits(0);
            rule.setRateLimitLastCode(null);
        }
        ruleRepository.save(rule);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.resumed",
                "ingest_rule",
                rule.getId(),
                Map.of(),
                ctx == null ? null : ctx.ip());
        return toRuleDto(rule);
    }

    @Override
    public IngestDtos.GrabberRule resumeRateLimit(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        Instant now = Instant.now();
        if (!rule.isRateLimitPaused(now) && rule.getRateLimitPausedUntil() == null) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Rule is not paused by VK rate limit");
        }
        if (rateLimitPause != null) {
            rateLimitPause.clearManual(
                    rule,
                    tokenProvider
                            .resolveVkToken(rule.getWorkspaceId(), rule.getTargetChannelId())
                            .orElse(null),
                    now);
        } else {
            rule.clearRateLimitPause();
            rule.setRateLimitConsecutiveHits(0);
            rule.setRateLimitLastCode(null);
            rule.setUpdatedAt(now);
        }
        if ("active".equals(rule.getStatus())) {
            rule.setNextRunAt(now);
        }
        ruleRepository.save(rule);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.rate_limit_resumed",
                "ingest_rule",
                rule.getId(),
                Map.of(),
                ctx == null ? null : ctx.ip());
        return toRuleDto(rule);
    }

    @Override
    public IngestDtos.GrabberRule archive(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        rule.setStatus("archived");
        rule.setUpdatedAt(Instant.now());
        ruleRepository.save(rule);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.archived",
                "ingest_rule",
                rule.getId(),
                Map.of(),
                ctx == null ? null : ctx.ip());
        return toRuleDto(rule);
    }

    @Override
    public IngestDtos.GrabberRule restore(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        if (!"archived".equals(rule.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Only archived rules can be restored");
        }
        planLimitService.ensureCanCreateGrabberRule(rule.getWorkspaceId());
        Instant now = Instant.now();
        rule.setStatus("paused");
        rule.setUpdatedAt(now);
        ruleRepository.save(rule);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.restored",
                "ingest_rule",
                rule.getId(),
                Map.of(),
                ctx == null ? null : ctx.ip());
        return toRuleDto(rule);
    }

    @Override
    public void deleteArchived(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        if (!"archived".equals(rule.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Only archived rules can be deleted");
        }
        itemRepository.deleteByRuleId(ruleId);
        runRepository.deleteByRuleId(ruleId);
        ruleRepository.delete(rule);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.rule.deleted",
                "ingest_rule",
                rule.getId(),
                Map.of(),
                ctx == null ? null : ctx.ip());
    }

    /**
     * No transaction on this entry point. A class-level transaction would stay open (and keep its
     * pooled connection) across {@code GrabberRunProcessor}, including media upload. Controllers
     * call this method with no transaction active, so nothing is suspended.
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IngestDtos.GrabberRun startRun(UUID userId, UUID ruleId, String idempotencyKey, ClientRequestContext ctx) {
        return idempotencyService.execute(
                userId,
                idempotencyKey,
                IDEMPOTENCY_SCOPE_RUN + "/" + ruleId,
                Map.of("ruleId", ruleId.toString()),
                IngestDtos.GrabberRun.class,
                () -> startRunOnce(userId, ruleId, ctx));
    }

    private IngestDtos.GrabberRun startRunOnce(UUID userId, UUID ruleId, ClientRequestContext ctx) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, rule.getProjectId());
        if (!"active".equals(rule.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Only active rules can be run manually");
        }
        Instant pauseNow = Instant.now();
        if (rule.isRateLimitPaused(pauseNow)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ProblemCodes.INGEST_RATE_LIMITED,
                    rule.getRateLimitPauseReason() == null
                            ? "Граббер приостановлен из-за лимита VK API"
                            : rule.getRateLimitPauseReason());
        }
        Instant since = Instant.now().minus(5, ChronoUnit.MINUTES);
        if (runRepository.countByRuleIdAndTriggerAndStartedAtAfter(ruleId, "manual", since) > 0) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ProblemCodes.INGEST_RATE_LIMITED,
                    "Manual run rate limit: at most once per 5 minutes");
        }

        GrabberRunQueueJdbc.QueuedRun queued =
                runQueue.enqueue(rule.getId(), rule.getWorkspaceId(), "manual", Instant.now());
        GrabberRunEntity run = runRepository.findById(queued.runId()).orElseThrow();
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.run.started",
                "ingest_run",
                run.getId(),
                Map.of("trigger", "manual"),
                ctx == null ? null : ctx.ip());
        return toRunDto(runRepository.findById(run.getId()).orElse(run));
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage.GrabberRunPage listRuns(UUID userId, UUID ruleId, CursorPage.Params page) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.view");
        access.requireVisibleProject(membership, rule.getProjectId());
        List<GrabberRunEntity> found = runRepository.findByRuleIdOrderByStartedAtDesc(ruleId);
        int limit = page == null ? 20 : page.limitOrDefault();
        CursorPages.Slice<GrabberRunEntity> slice =
                CursorPages.slice(found, page == null ? null : page.cursor(), limit, GrabberRunEntity::getId);
        return new CursorPage.GrabberRunPage(
                slice.items().stream().map(this::toRunDto).toList(), slice.nextCursor(), slice.hasMore());
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage.GrabberItemPage listItems(
            UUID userId, UUID ruleId, IngestDtos.ItemStatus status, CursorPage.Params page) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.view");
        access.requireVisibleProject(membership, rule.getProjectId());
        List<GrabberItemEntity> found = status == null
                ? itemRepository.findByRuleIdOrderByDetectedAtDesc(ruleId)
                : itemRepository.findByRuleIdAndStatusOrderByDetectedAtDesc(ruleId, status.name());
        int limit = page == null ? 20 : page.limitOrDefault();
        CursorPages.Slice<GrabberItemEntity> slice =
                CursorPages.slice(found, page == null ? null : page.cursor(), limit, GrabberItemEntity::getId);
        return new CursorPage.GrabberItemPage(
                slice.items().stream().map(this::toItemDto).toList(), slice.nextCursor(), slice.hasMore());
    }

    @Override
    @Transactional(readOnly = true)
    public IngestDtos.GrabberItem getItem(UUID userId, UUID itemId) {
        GrabberItemEntity item = requireItem(itemId);
        AutomationRuleEntity rule = requireRule(item.getRuleId());
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.view");
        access.requireVisibleProject(membership, rule.getProjectId());
        return toItemDto(item);
    }

    /** See {@link #startRun}: approve/retry downloads media and must not hold a DB connection. */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IngestDtos.GrabberItem approve(
            UUID userId,
            UUID itemId,
            IngestDtos.GrabberItemApproveRequest request,
            String idempotencyKey,
            ClientRequestContext ctx) {
        return idempotencyService.execute(
                userId,
                idempotencyKey,
                IDEMPOTENCY_SCOPE_APPROVE + "/" + itemId,
                request == null ? Map.of() : request,
                IngestDtos.GrabberItem.class,
                () -> approveOnce(userId, itemId, request == null ? null : request.scheduledAt(), null, ctx, false));
    }

    @Override
    public IngestDtos.GrabberItem reject(
            UUID userId, UUID itemId, IngestDtos.GrabberItemRejectRequest request, ClientRequestContext ctx) {
        GrabberItemEntity item = requireItem(itemId);
        AutomationRuleEntity rule = requireRule(item.getRuleId());
        WorkspaceMembership membership =
                access.requirePermission(rule.getWorkspaceId(), userId, "automations.moderate");
        access.requireVisibleProject(membership, rule.getProjectId());
        if (!"pending_moderation".equals(item.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Item is not pending moderation");
        }
        Instant now = Instant.now();
        item.setStatus("rejected");
        item.setSkipReason(request == null ? null : request.reason());
        item.setModeratedBy(userId);
        item.setModeratedAt(now);
        item.setUpdatedAt(now);
        itemRepository.save(item);
        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                "ingest.item.rejected",
                "ingest_item",
                item.getId(),
                Map.of("reason", request == null || request.reason() == null ? "" : request.reason()),
                ctx == null ? null : ctx.ip());
        return toItemDto(item);
    }

    /** See {@link #startRun}. */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IngestDtos.GrabberItem editAndApprove(
            UUID userId,
            UUID itemId,
            IngestDtos.GrabberItemEditApproveRequest request,
            String idempotencyKey,
            ClientRequestContext ctx) {
        return idempotencyService.execute(
                userId,
                idempotencyKey,
                IDEMPOTENCY_SCOPE_APPROVE + "/edit/" + itemId,
                request,
                IngestDtos.GrabberItem.class,
                () -> approveOnce(userId, itemId, request.scheduledAt(), request.contentText(), ctx, true));
    }

    private IngestDtos.GrabberItem approveOnce(
            UUID userId,
            UUID itemId,
            Instant scheduledAt,
            String overrideText,
            ClientRequestContext ctx,
            boolean edited) {
        GrabberItemEntity item = requireItem(itemId);
        AutomationRuleEntity rule = requireRule(item.getRuleId());
        WorkspaceMembership membership =
                access.requirePermission(rule.getWorkspaceId(), userId, "automations.moderate");
        access.requireVisibleProject(membership, rule.getProjectId());
        access.requireAction(
                membership, "posts.schedule", ru.posts.security.rbac.RbacEvaluationContext.workspaceOnly());

        if (item.getPostId() != null) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Item already approved/published");
        }
        if (!"pending_moderation".equals(item.getStatus())
                && !"approved".equals(item.getStatus())
                && !"publish_failed".equals(item.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Item is not approvable");
        }

        Instant now = Instant.now();
        ChannelEntity channel = channelRepository
                .findByIdAndDeletedAtIsNull(rule.getTargetChannelId())
                .orElse(null);
        if (item.getTargetChannelIds().isEmpty()
                || (rule.getTargetChannelIds().size() > 1 && !grabberProperties.isMultiTargetEnabled())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "No available destinations");
        }
        if (rule.getTargetChannelIds().size() == 1
                && !GrabberChannelAccess.canPublish(tokenProvider, channel, rule.getWorkspaceId())) {
            item.setStatus(GrabberChannelAccess.RECONNECT_STATUS);
            item.setSkipReason(GrabberChannelAccess.RECONNECT_REASON);
            item.setUpdatedAt(now);
            itemRepository.save(item);
            return toItemDto(item);
        }
        if (overrideText != null) {
            item.setEditedText(overrideText);
            item.setContentText(overrideText);
        }
        Instant requested = scheduledAt == null ? now : scheduledAt;
        Instant lastAccepted = itemRepository
                .findFirstByRuleIdAndStatusInOrderByDetectedAtDesc(
                        rule.getId(), List.of("scheduled", "published", "approved"))
                .map(GrabberItemEntity::getDetectedAt)
                .orElse(null);
        Instant base = GrabberPublishSchedule.spacedBase(rule.getConfig(), now, lastAccepted);
        if (requested.isAfter(base)) {
            base = requested;
        }
        GrabberPostFactory.PublishResult published = postFactory.publishItem(rule, item, userId, overrideText, base);
        item.setModeratedBy(userId);
        item.setModeratedAt(now);

        item.setUpdatedAt(now);
        itemRepository.save(item);

        auditRecorder.record(
                rule.getWorkspaceId(),
                userId,
                edited ? "ingest.item.edit_approved" : "ingest.item.approved",
                "ingest_item",
                item.getId(),
                Map.of(
                        "postId",
                        published.postId() == null ? "" : published.postId().toString()),
                ctx == null ? null : ctx.ip());
        return toItemDto(item);
    }

    /** See {@link #startRun}. Bulk approve calls {@link #approveOnce} on this instance, still outside a transaction. */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IngestDtos.GrabberBulkModerationResponse bulk(
            UUID userId, IngestDtos.GrabberBulkModerationRequest request, ClientRequestContext ctx) {
        GrabberItemEntity first = requireItem(request.itemIds().getFirst());
        AutomationRuleEntity firstRule = requireRule(first.getRuleId());
        WorkspaceMembership membership =
                access.requirePermission(firstRule.getWorkspaceId(), userId, "automations.moderate");
        access.requireVisibleProject(membership, firstRule.getProjectId());

        int ok = 0;
        List<UUID> failed = new ArrayList<>();
        for (UUID itemId : request.itemIds()) {
            try {
                if (request.action() == IngestDtos.BulkAction.approve) {
                    approveOnce(userId, itemId, request.scheduledAt(), null, ctx, false);
                } else {
                    reject(userId, itemId, new IngestDtos.GrabberItemRejectRequest(request.reason()), ctx);
                }
                ok++;
            } catch (RuntimeException ex) {
                failed.add(itemId);
            }
        }
        auditRecorder.record(
                first.getWorkspaceId(),
                userId,
                "ingest.bulk_moderated",
                "ingest_item",
                first.getId(),
                Map.of(
                        "action",
                        request.action().name(),
                        "count",
                        request.itemIds().size(),
                        "succeeded",
                        ok),
                ctx == null ? null : ctx.ip());
        return new IngestDtos.GrabberBulkModerationResponse(ok, failed.size(), failed);
    }

    @Override
    @Transactional(readOnly = true)
    public IngestDtos.IngestPreviewResponse preview(
            UUID userId, UUID workspaceId, IngestDtos.IngestPreviewRequest request) {
        access.requirePermission(workspaceId, userId, "automations.view");
        requireWebsiteEnabled(request.type());
        int limit = request.limit() == null ? 5 : Math.min(20, Math.max(1, request.limit()));
        List<SourceCandidate> candidates;
        try {
            if (request.type() == IngestDtos.RuleType.rss) {
                SsrfGuard.validateHttpUrl(request.rssUrl(), ssrfProperties.getAllowedHosts());
                candidates = rssFetcher.fetch(request.rssUrl(), limit);
            } else if (request.type() == IngestDtos.RuleType.website) {
                websiteFetcher.validateUrls(request.websiteUrls());
                candidates = websiteFetcher.fetch(request.websiteUrls(), request.websiteSelector());
            } else {
                List<String> ids = SourceIdNormalizer.requireValid(request.sourceIds(), 50);
                candidates = new ArrayList<>(readGateway.preview(workspaceId, null, ids, limit));
            }
        } catch (GrabberReadException ex) {
            throw readFailure(ex);
        } catch (SsrfBlockedException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.INGEST_SSRF_BLOCKED, ex.getMessage());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ProblemCodes.INGEST_SOURCE_UNREACHABLE,
                    ex.getMessage() == null ? "Source unreachable" : GrabberLogRedactor.redact(ex.getMessage()));
        }
        List<IngestDtos.GrabberItem> items = candidates.stream()
                .limit(limit)
                .map(c -> new IngestDtos.GrabberItem(
                        null,
                        null,
                        null,
                        workspaceId,
                        c.sourceNetwork(),
                        c.sourceId(),
                        c.remotePostId(),
                        c.sourcePermalink(),
                        c.sourceName(),
                        c.contentText(),
                        ContentHasher.hash(c.contentText(), c.mediaHashes(), c.attachmentCanonicalIds()),
                        IngestDtos.ItemStatus.discovered,
                        null,
                        null,
                        Instant.now(),
                        null,
                        null,
                        List.of()))
                .toList();
        return new IngestDtos.IngestPreviewResponse(items);
    }

    private Map<String, Object> buildConfigOr422(IngestDtos.RuleType type, IngestDtos.GrabberConfig dto) {
        try {
            return buildConfig(type, dto);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
        }
    }

    private Map<String, Object> buildConfig(IngestDtos.RuleType type, IngestDtos.GrabberConfig dto) {
        Map<String, Object> raw = new LinkedHashMap<>();
        if (dto != null) {
            if (dto.sourceIds() != null) {
                raw.put("source_ids", dto.sourceIds());
            }
            if (dto.rssUrl() != null) {
                raw.put("rss_url", dto.rssUrl());
            }
            if (dto.websiteUrls() != null) {
                raw.put("website_urls", dto.websiteUrls());
            }
            if (dto.websiteSelector() != null) {
                raw.put("website_selector", dto.websiteSelector());
            }
            if (dto.scanIntervalMinutes() != null) {
                raw.put("scan_interval_minutes", dto.scanIntervalMinutes());
            }
            if (dto.publishMode() != null) {
                raw.put("publish_mode", dto.publishMode().name());
            }
            if (dto.targetMode() != null) {
                raw.put("target_mode", dto.targetMode().wire());
            }
            if (dto.scheduleMode() != null) {
                raw.put("schedule_mode", dto.scheduleMode());
            }
            if (dto.publishDelayMinutes() != null) {
                raw.put("publish_delay_minutes", dto.publishDelayMinutes());
            }
            if (dto.filters() != null) {
                raw.put("filters", dto.filters());
            }
            if (dto.transform() != null) {
                raw.put("transform", dto.transform());
            }
            if (dto.attribution() != null) {
                raw.put("attribution", dto.attribution());
            }
            if (dto.limits() != null) {
                raw.put("limits", dto.limits());
            }
            if (dto.reliability() != null) {
                raw.put("reliability", dto.reliability());
            }
            if (dto.schedule() != null) {
                raw.put("schedule", dto.schedule());
            }
            if (dto.firstComment() != null) {
                raw.put("first_comment", dto.firstComment());
            }
            if (dto.macros() != null) {
                raw.put("macros", dto.macros());
            }
            if (dto.aiRewriteEnabled() != null) {
                raw.put("ai_rewrite_enabled", dto.aiRewriteEnabled());
            }
            if (dto.rssMaxItemsPerRun() != null) {
                raw.put("rss_max_items_per_run", dto.rssMaxItemsPerRun());
            }
            if (dto.importHistory() != null) {
                raw.put("import_history", dto.importHistory());
            }
            if (dto.configVersion() != null) {
                raw.put("config_version", dto.configVersion());
            }
        }
        Map<String, Object> config = GrabberConfigSupport.withDefaults(raw);
        if (type == IngestDtos.RuleType.grabber) {
            List<String> normalized = SourceIdNormalizer.normalizeAll(GrabberConfigSupport.sourceIds(config));
            config.put("source_ids", normalized);
        }
        return config;
    }

    private void validateConfig(IngestDtos.RuleType type, Map<String, Object> config) {
        try {
            GrabberConfigSupport.scanIntervalMinutes(config);
            GrabberConfigSupport.validateSettings(config);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
        }
        try {
            GrabberModeRestrictions.validate(
                    config, type == null ? null : type.name(), grabberProperties.isPostponedRepostEnabled());
        } catch (IllegalArgumentException ex) {
            log.warn("Grabber config rejected type={} detail={}", type, ex.getMessage());
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
        }
        List<String> attachmentErrors = UserAttachmentsSpec.validate(GrabberConfigSupport.userAttachments(config));
        if (!attachmentErrors.isEmpty()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ProblemCodes.VALIDATION_FAILED,
                    "transform.user_attachments: " + String.join("; ", attachmentErrors));
        }
        if (type == IngestDtos.RuleType.grabber) {
            try {
                SourceIdNormalizer.requireValid(
                        GrabberConfigSupport.sourceIds(config), GrabberConfigSupport.MAX_SOURCES_PER_RULE);
            } catch (IllegalArgumentException ex) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
            }
        }
        if (type == IngestDtos.RuleType.rss) {
            String url = GrabberConfigSupport.rssUrl(config);
            try {
                SsrfGuard.validateHttpUrl(url, ssrfProperties.getAllowedHosts());
            } catch (SsrfBlockedException ex) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.INGEST_SSRF_BLOCKED, ex.getMessage());
            }
        }
        if (type == IngestDtos.RuleType.website) {
            try {
                websiteFetcher.validateUrls(GrabberConfigSupport.websiteUrls(config));
            } catch (SsrfBlockedException ex) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.INGEST_SSRF_BLOCKED, ex.getMessage());
            } catch (IllegalArgumentException ex) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
            }
        }
    }

    private List<UUID> parseTargets(UUID single, List<UUID> many) {
        if (many == null && single != null) return List.of(single);
        if (many == null
                || many.isEmpty()
                || many.size() > 3000
                || many.stream().anyMatch(java.util.Objects::isNull)
                || many.stream().distinct().count() != many.size()
                || (single != null && !many.equals(List.of(single)))) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, "Invalid targetChannelIds");
        }
        return List.copyOf(many);
    }

    private void validateTargets(AutomationRuleEntity rule, Map<String, Object> config) {
        List<UUID> ids = rule.getTargetChannelIds();
        if (ids.size() > 1 && !grabberProperties.isMultiTargetEnabled()) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Multi-target grabber disabled");
        }
        var channels = channelRepository.findAllById(ids);
        if (channels.size() != ids.size())
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found");
        for (ChannelEntity target : channels) {
            if (!rule.getWorkspaceId().equals(target.getWorkspaceId())
                    || target.getDeletedAt() != null
                    || (target.getProjectId() != null && !target.getProjectId().equals(rule.getProjectId()))) {
                throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found");
            }
            if (!"active".equals(target.getStatus()))
                throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Inactive target");
            if (ids.size() > 1 || "grabber".equals(rule.getType()))
                requireGrabberCommunity(IngestDtos.RuleType.grabber, target);
            if ("grabber".equals(rule.getType())
                    && GrabberConfigSupport.sourceIds(config).stream().anyMatch(id -> id.replaceFirst("^-", "")
                            .equals(target.getExternalId().replaceFirst("^-", "")))) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        ProblemCodes.VALIDATION_FAILED,
                        "Source cannot be a destination");
            }
        }
    }

    private void requireGrabberCommunity(IngestDtos.RuleType type, ChannelEntity channel) {
        if (type != IngestDtos.RuleType.grabber || channel == null) {
            return;
        }
        try {
            GrabberTargetGuard.requireCommunity(channel.getNetwork(), channel.getType());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
        }
    }

    private void requireWebsiteEnabled(IngestDtos.RuleType type) {
        if (type == IngestDtos.RuleType.website && !grabberProperties.isWebsiteEnabled()) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Website grabber is not enabled");
        }
    }

    private ChannelEntity requireChannel(UUID workspaceId, UUID channelId) {
        ChannelEntity channel = channelRepository
                .findByIdAndDeletedAtIsNull(channelId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found"));
        if (!channel.getWorkspaceId().equals(workspaceId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found");
        }
        if ("reauth_required".equals(channel.getStatus())) {
            throw new ApiException(
                    HttpStatus.CONFLICT, ProblemCodes.CHANNEL_REAUTH_REQUIRED, "Channel requires reauth");
        }
        return channel;
    }

    private AutomationRuleEntity requireRule(UUID ruleId) {
        return ruleRepository
                .findById(ruleId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Rule not found"));
    }

    private GrabberItemEntity requireItem(UUID itemId) {
        return itemRepository
                .findById(itemId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Item not found"));
    }

    private ru.posts.grabber.schedule.SafeAutoScheduleService safeAutoSchedule;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSafeAutoSchedule(ru.posts.grabber.schedule.SafeAutoScheduleService safeAutoSchedule) {
        this.safeAutoSchedule = safeAutoSchedule;
    }

    private IngestDtos.GrabberRule toRuleDto(AutomationRuleEntity rule) {
        ru.posts.grabber.schedule.SafeAutoScheduleService.Pause safePause =
                safeAutoSchedule == null ? null : safeAutoSchedule.activePause(rule, Instant.now());
        long copied = itemRepository.countByRuleIdAndStatus(rule.getId(), "scheduled")
                + itemRepository.countByRuleIdAndStatus(rule.getId(), "published");
        return new IngestDtos.GrabberRule(
                rule.getId(),
                rule.getWorkspaceId(),
                rule.getProjectId(),
                IngestDtos.RuleType.valueOf(rule.getType()),
                rule.getName(),
                rule.getTargetChannelIds().size() == 1 ? rule.getTargetChannelId() : null,
                rule.getTargetChannelIds(),
                IngestDtos.RuleStatus.valueOf(rule.getStatus()),
                toConfigDto(rule.getConfig()),
                rule.getConfigVersion(),
                rule.getUserResponsibilityAcceptedAt(),
                rule.getUserResponsibilityAcceptedBy(),
                rule.getLastRunAt(),
                rule.getNextRunAt(),
                rule.getConsecutiveFailures(),
                rule.getCreatedBy(),
                rule.getCreatedAt(),
                rule.getUpdatedAt(),
                rule.getVersion(),
                copied,
                activePauseUntil(rule),
                activePauseReason(rule),
                safePause == null ? null : safePause.until(),
                safePause == null ? null : safePause.reason());
    }

    private static Instant activePauseUntil(AutomationRuleEntity rule) {
        Instant until = rule.getRateLimitPausedUntil();
        if (until == null || !until.isAfter(Instant.now())) {
            return null;
        }
        return until;
    }

    private static String activePauseReason(AutomationRuleEntity rule) {
        return activePauseUntil(rule) == null ? null : rule.getRateLimitPauseReason();
    }

    @SuppressWarnings("unchecked")
    private IngestDtos.GrabberConfig toConfigDto(Map<String, Object> config) {
        Map<String, Object> c = GrabberConfigSupport.withDefaults(config);
        IngestDtos.PublishMode mode = IngestDtos.PublishMode.valueOf(GrabberConfigSupport.publishMode(c));
        return new IngestDtos.GrabberConfig(
                GrabberConfigSupport.sourceIds(c),
                GrabberConfigSupport.rssUrl(c),
                GrabberConfigSupport.websiteUrls(c),
                GrabberConfigSupport.websiteSelector(c),
                GrabberConfigSupport.scanIntervalMinutes(c),
                mode,
                IngestDtos.TargetMode.fromWire(GrabberConfigSupport.targetMode(c)),
                String.valueOf(c.getOrDefault("schedule_mode", "immediate")),
                c.get("publish_delay_minutes") instanceof Number n ? n.intValue() : 0,
                (Map<String, Object>) c.get("filters"),
                (Map<String, Object>) c.get("transform"),
                (Map<String, Object>) c.get("attribution"),
                (Map<String, Object>) c.get("limits"),
                (Map<String, Object>) c.get("reliability"),
                (Map<String, Object>) c.get("schedule"),
                (Map<String, Object>) c.get("first_comment"),
                (Map<String, Object>) c.get("macros"),
                Boolean.TRUE.equals(c.get("ai_rewrite_enabled")),
                c.get("rss_max_items_per_run") instanceof Number n ? n.intValue() : 20,
                GrabberConfigSupport.importHistoryOverride(c),
                c.get("config_version") instanceof Number n
                        ? n.intValue()
                        : GrabberConfigSupport.CURRENT_CONFIG_VERSION);
    }

    @Override
    public IngestDtos.GrabberRule cloneConfig(
            UUID userId, UUID ruleId, IngestDtos.GrabberCloneConfigRequest request, ClientRequestContext ctx) {
        AutomationRuleEntity target = requireRule(ruleId);
        WorkspaceMembership membership =
                access.requirePermission(target.getWorkspaceId(), userId, "automations.manage");
        access.requireVisibleProject(membership, target.getProjectId());
        if ("archived".equals(target.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Rule is archived");
        }
        AutomationRuleEntity source = requireRule(request.sourceRuleId());
        if (!source.getWorkspaceId().equals(target.getWorkspaceId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Source rule not found");
        }
        Map<String, Object> sourceCfg = GrabberConfigSupport.withDefaults(source.getConfig());
        Map<String, Object> targetCfg = GrabberConfigSupport.withDefaults(target.getConfig());
        // Import settings only — keep target sources / rss / website / publish_mode defaults intact unless present
        for (String key : List.of(
                "filters",
                "transform",
                "attribution",
                "limits",
                "reliability",
                "schedule",
                "first_comment",
                "macros",
                "target_mode")) {
            if (sourceCfg.get(key) != null) {
                targetCfg.put(key, sourceCfg.get(key));
            }
        }
        targetCfg = GrabberConfigSupport.withDefaults(targetCfg);
        validateConfig(IngestDtos.RuleType.valueOf(target.getType()), targetCfg);
        Instant now = Instant.now();
        target.setConfig(targetCfg);
        target.setConfigVersion(target.getConfigVersion() + 1);
        target.setUpdatedAt(now);
        ruleRepository.save(target);
        auditRecorder.record(
                target.getWorkspaceId(),
                userId,
                "ingest.rule.clone_config",
                "ingest_rule",
                target.getId(),
                Map.of("sourceRuleId", source.getId().toString()),
                ctx == null ? null : ctx.ip());
        return toRuleDto(target);
    }

    @Override
    @Transactional(readOnly = true)
    public IngestDtos.GrabberItemsExport exportItems(
            UUID userId, UUID ruleId, IngestDtos.ItemStatus status, IngestDtos.ExportFormat format) {
        AutomationRuleEntity rule = requireRule(ruleId);
        WorkspaceMembership membership = access.requirePermission(rule.getWorkspaceId(), userId, "automations.view");
        access.requireVisibleProject(membership, rule.getProjectId());
        List<GrabberItemEntity> found = status == null
                ? itemRepository.findByRuleIdOrderByDetectedAtDesc(ruleId)
                : itemRepository.findByRuleIdAndStatusOrderByDetectedAtDesc(ruleId, status.name());
        List<GrabberHistoryExporter.Row> rows = found.stream()
                .map(item -> new GrabberHistoryExporter.Row(
                        rule.getName(),
                        item.getRemotePostId(),
                        item.getSourceId(),
                        item.getPostId() == null ? "" : item.getPostId().toString(),
                        item.getDetectedAt(),
                        item.getStatus(),
                        item.getSkipReason(),
                        item.getSourcePermalink()))
                .toList();
        IngestDtos.ExportFormat fmt = format == null ? IngestDtos.ExportFormat.csv : format;
        if (fmt == IngestDtos.ExportFormat.xlsx) {
            return new IngestDtos.GrabberItemsExport(
                    "grabber-" + ruleId + ".xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    GrabberHistoryExporter.toXlsx(rows));
        }
        return new IngestDtos.GrabberItemsExport(
                "grabber-" + ruleId + ".csv", "text/csv; charset=utf-8", GrabberHistoryExporter.toCsv(rows));
    }

    private IngestDtos.GrabberRun toRunDto(GrabberRunEntity run) {
        List<IngestDtos.GrabberSourceResult> sources =
                runSourceRepository.findByRunIdOrderByCreatedAtAsc(run.getId()).stream()
                        .map(IngestServiceImpl::toSourceResult)
                        .toList();
        return new IngestDtos.GrabberRun(
                run.getId(),
                run.getRuleId(),
                run.getWorkspaceId(),
                run.getTrigger(),
                run.getStatus(),
                run.getStartedAt(),
                run.getFinishedAt(),
                run.getSourcesScanned(),
                run.getItemsFound(),
                run.getItemsNew(),
                run.getItemsDeduped(),
                run.getItemsPublished(),
                run.getErrorCode(),
                run.getErrorMessage(),
                run.getTraceId(),
                sources);
    }

    private static IngestDtos.GrabberSourceResult toSourceResult(GrabberRunSourceEntity row) {
        return new IngestDtos.GrabberSourceResult(
                row.getSourceKey(), row.getOwnerId(), row.getStatus(), row.getReason(), row.getVkErrorCode());
    }

    private void resolveCommunitySources(UUID workspaceId, UUID channelId, Map<String, Object> config) {
        List<String> ids = GrabberConfigSupport.sourceIds(config);
        boolean needsLookup = false;
        for (String id : ids) {
            if (id != null && !id.matches("-?\\d+")) {
                needsLookup = true;
                break;
            }
        }
        if (!needsLookup) {
            return;
        }
        try {
            config.put("source_ids", readGateway.resolve(workspaceId, channelId, ids));
        } catch (GrabberReadException ex) {
            throw readFailure(ex);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.VALIDATION_FAILED, ex.getMessage());
        }
    }

    private static ApiException readFailure(GrabberReadException ex) {
        String code = "grabber_token_missing".equals(ex.code())
                ? ProblemCodes.VALIDATION_FAILED
                : ProblemCodes.INGEST_SOURCE_UNREACHABLE;
        if ("grabber_read_unavailable".equals(ex.code())) {
            return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ex.code(), ex.getMessage());
        }
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, ex.getMessage());
    }

    private IngestDtos.GrabberItem toItemDto(GrabberItemEntity item) {
        return new IngestDtos.GrabberItem(
                item.getId(),
                item.getRuleId(),
                item.getRunId(),
                item.getWorkspaceId(),
                item.getSourceNetwork(),
                item.getSourceId(),
                item.getRemotePostId(),
                item.getSourcePermalink(),
                item.getSourceName(),
                item.getContentText(),
                item.getContentHash(),
                IngestDtos.ItemStatus.valueOf(item.getStatus()),
                item.getSkipReason(),
                item.getPostId(),
                item.getDetectedAt(),
                item.getModeratedAt(),
                item.getModeratedBy(),
                item.getTargetChannelIds());
    }
}
