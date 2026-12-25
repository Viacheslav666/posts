package ru.posts.api.autopub;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.autopub.AutopubDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.autopub.catalog.AutopubCatalog;
import ru.posts.autopub.catalog.AutopubModuleInfo;
import ru.posts.autopub.content.AutopubContentEngine;
import ru.posts.autopub.content.AutopubDraft;
import ru.posts.autopub.run.AutopubRunner;
import ru.posts.autopub.run.AutopubTokenResolver;
import ru.posts.autopub.schedule.AutopubSchedule;
import ru.posts.autopub.ssrf.AutopubSsrfException;
import ru.posts.autopub.ssrf.AutopubSsrfGuard;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.AutopubRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.repository.AutopubRuleRepository;
import ru.posts.persistence.repository.ChannelRepository;

@Service
@Profile("!openapi")
public class AutopubServiceImpl implements AutopubService {

    private final WorkspaceAccessService access;
    private final AutopubRuleRepository rules;
    private final ChannelRepository channels;
    private final AutopubContentEngine engine;
    private final AutopubRunner runner;
    private final AutopubTokenResolver tokens;

    public AutopubServiceImpl(
            WorkspaceAccessService access,
            AutopubRuleRepository rules,
            ChannelRepository channels,
            AutopubContentEngine engine,
            AutopubRunner runner,
            AutopubTokenResolver tokens) {
        this.access = access;
        this.rules = rules;
        this.channels = channels;
        this.engine = engine;
        this.runner = runner;
        this.tokens = tokens;
    }

    @Override
    public AutopubDtos.AutopubModuleList listModules() {
        List<AutopubDtos.AutopubModule> items = new ArrayList<>();
        for (AutopubModuleInfo info : AutopubCatalog.all()) {
            items.add(toModule(info));
        }
        return new AutopubDtos.AutopubModuleList(items);
    }

    @Override
    public AutopubDtos.AutopubPreviewResponse preview(
            UUID userId, String type, AutopubDtos.AutopubPreviewRequest request) {
        if (!AutopubCatalog.known(type)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Unknown module");
        }
        UUID workspaceId = request == null ? null : request.workspaceId();
        if (workspaceId != null) {
            access.requirePermission(workspaceId, userId, "automations.view");
        }
        Map<String, Object> config = request == null || request.config() == null ? Map.of() : request.config();
        validateConfig(type, config);
        ChannelEntity channel = null;
        if (request != null && request.channelId() != null) {
            channel = channels.findByIdAndDeletedAtIsNull(request.channelId()).orElse(null);
            if (channel != null) {
                access.requirePermission(channel.getWorkspaceId(), userId, "automations.view");
            }
        }
        try {
            AutopubDraft draft = engine.generate(
                    type,
                    config,
                    List.of(),
                    channel == null ? "Europe/Moscow" : channel.getTimezone(),
                    Instant.now(),
                    channel == null ? null : tokens.groupToken(channel),
                    channel == null ? null : channel.getExternalId(),
                    true);
            return new AutopubDtos.AutopubPreviewResponse(
                    draft.text(), draft.attachments() == null ? List.of() : draft.attachments(), draft.poll());
        } catch (AutopubSsrfException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.INGEST_SSRF_BLOCKED, ex.getMessage());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AutopubDtos.AutopubRuleList listRules(UUID userId, UUID workspaceId, String moduleType, UUID channelId) {
        access.requirePermission(workspaceId, userId, "automations.view");
        List<AutopubRuleEntity> rows;
        if (moduleType != null && !moduleType.isBlank() && channelId != null) {
            rows = rules.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                    .filter(rule -> moduleType.equals(rule.getModuleType()) && channelId.equals(rule.getChannelId()))
                    .toList();
        } else if (moduleType != null && !moduleType.isBlank()) {
            rows = rules.findByWorkspaceIdAndModuleTypeOrderByCreatedAtDesc(workspaceId, moduleType);
        } else if (channelId != null) {
            rows = rules.findByWorkspaceIdAndChannelIdOrderByCreatedAtDesc(workspaceId, channelId);
        } else {
            rows = rules.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        }
        List<AutopubDtos.AutopubRule> items = new ArrayList<>();
        for (AutopubRuleEntity row : rows) {
            items.add(toRule(row));
        }
        return new AutopubDtos.AutopubRuleList(items);
    }

    @Override
    @Transactional
    public AutopubDtos.AutopubRuleList createRules(UUID userId, AutopubDtos.AutopubRuleCreate request) {
        access.requirePermission(request.workspaceId(), userId, "automations.manage");
        if (!AutopubCatalog.known(request.moduleType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Unknown module");
        }
        Map<String, Object> config = request.config() == null ? Map.of() : request.config();
        validateConfig(request.moduleType(), config);
        List<AutopubDtos.AutopubRule> created = new ArrayList<>();
        Instant now = Instant.now();
        for (UUID channelId : request.channelIds()) {
            ChannelEntity channel = requireVkChannel(request.workspaceId(), channelId);
            AutopubRuleEntity rule = new AutopubRuleEntity();
            rule.setId(UuidV7.generate());
            rule.setWorkspaceId(request.workspaceId());
            rule.setChannelId(channel.getId());
            rule.setModuleType(request.moduleType());
            rule.setEnabled(request.enabled() == null || request.enabled());
            rule.setScheduleType(normalizeSchedule(request.scheduleType()));
            rule.setScheduleTime(request.scheduleTime() == null ? "09:00" : request.scheduleTime());
            rule.setScheduleTimezone(
                    request.scheduleTimezone() == null
                                    || request.scheduleTimezone().isBlank()
                            ? channel.getTimezone()
                            : request.scheduleTimezone());
            rule.setIntervalMinutes(request.intervalMinutes());
            rule.setConfigJson(config);
            rule.setNextRunAt(AutopubSchedule.nextRun(
                    rule.getScheduleType(),
                    rule.getScheduleTime(),
                    rule.getScheduleTimezone(),
                    rule.getIntervalMinutes(),
                    rule.getConfigJson(),
                    now));
            rule.setCreatedBy(userId);
            rule.setCreatedAt(now);
            rule.setUpdatedAt(now);
            rules.save(rule);
            created.add(toRule(rule));
        }
        return new AutopubDtos.AutopubRuleList(created);
    }

    @Override
    @Transactional
    public AutopubDtos.AutopubRule patchRule(UUID userId, UUID ruleId, AutopubDtos.AutopubRulePatch request) {
        AutopubRuleEntity rule = rules.findById(ruleId).orElseThrow(AutopubServiceImpl::notFound);
        access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        if (request.enabled() != null) {
            rule.setEnabled(request.enabled());
        }
        if (request.scheduleType() != null) {
            rule.setScheduleType(normalizeSchedule(request.scheduleType()));
        }
        if (request.scheduleTime() != null) {
            rule.setScheduleTime(request.scheduleTime());
        }
        if (request.scheduleTimezone() != null) {
            rule.setScheduleTimezone(request.scheduleTimezone());
        }
        if (request.intervalMinutes() != null) {
            rule.setIntervalMinutes(request.intervalMinutes());
        }
        if (request.config() != null) {
            validateConfig(rule.getModuleType(), request.config());
            rule.setConfigJson(request.config());
        }
        Instant now = Instant.now();
        rule.setNextRunAt(AutopubSchedule.nextRun(
                rule.getScheduleType(),
                rule.getScheduleTime(),
                rule.getScheduleTimezone(),
                rule.getIntervalMinutes(),
                rule.getConfigJson(),
                now));
        rule.setUpdatedAt(now);
        rules.save(rule);
        return toRule(rule);
    }

    @Override
    @Transactional
    public void deleteRule(UUID userId, UUID ruleId) {
        AutopubRuleEntity rule = rules.findById(ruleId).orElseThrow(AutopubServiceImpl::notFound);
        access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        rules.delete(rule);
    }

    @Override
    public AutopubDtos.AutopubRunResponse runRule(UUID userId, UUID ruleId) {
        AutopubRuleEntity rule = rules.findById(ruleId).orElseThrow(AutopubServiceImpl::notFound);
        access.requirePermission(rule.getWorkspaceId(), userId, "automations.manage");
        AutopubRuleEntity updated = runner.runRule(ruleId, Instant.now(), true);
        return new AutopubDtos.AutopubRunResponse(toRule(updated));
    }

    private ChannelEntity requireVkChannel(UUID workspaceId, UUID channelId) {
        ChannelEntity channel = channels.findByIdAndDeletedAtIsNull(channelId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found"));
        if (!workspaceId.equals(channel.getWorkspaceId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found");
        }
        if (!"vk".equals(channel.getNetwork())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Autopub is available for VK");
        }
        return channel;
    }

    private void validateConfig(String type, Map<String, Object> config) {
        try {
            if ("rss".equals(type) && config.get("feedUrl") != null) {
                AutopubSsrfGuard.validateHttpUrl(String.valueOf(config.get("feedUrl")));
            }
            if ("json".equals(type) && config.get("url") != null) {
                AutopubSsrfGuard.validateHttpUrl(String.valueOf(config.get("url")));
            }
        } catch (AutopubSsrfException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.INGEST_SSRF_BLOCKED, ex.getMessage());
        }
    }

    private AutopubDtos.AutopubRule toRule(AutopubRuleEntity rule) {
        String title = channels.findByIdAndDeletedAtIsNull(rule.getChannelId())
                .map(ChannelEntity::getTitle)
                .orElse("");
        return new AutopubDtos.AutopubRule(
                rule.getId(),
                rule.getWorkspaceId(),
                rule.getChannelId(),
                title,
                rule.getModuleType(),
                rule.isEnabled(),
                rule.getScheduleType(),
                rule.getScheduleTime(),
                rule.getScheduleTimezone(),
                rule.getIntervalMinutes(),
                rule.getConfigJson(),
                rule.getNextRunAt(),
                rule.getLastRunAt(),
                rule.getLastStatus(),
                rule.getLastError(),
                rule.getCreatedAt(),
                rule.getUpdatedAt());
    }

    private static AutopubDtos.AutopubModule toModule(AutopubModuleInfo info) {
        return new AutopubDtos.AutopubModule(
                info.type(),
                info.title(),
                info.description(),
                info.icon(),
                info.configSchema(),
                info.exampleText(),
                info.exampleAttachments());
    }

    private static String normalizeSchedule(String scheduleType) {
        if (scheduleType == null || scheduleType.isBlank()) {
            return "daily";
        }
        String value = scheduleType.toLowerCase(Locale.ROOT);
        if (!List.of("daily", "interval", "cron").contains(value)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Unknown schedule type");
        }
        return value;
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Rule not found");
    }
}
