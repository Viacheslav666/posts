package ru.posts.autopub.run;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.autopub.content.AutopubContentEngine;
import ru.posts.autopub.content.AutopubDraft;
import ru.posts.autopub.publish.AutopubPublisher;
import ru.posts.autopub.schedule.AutopubSchedule;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.AutopubHistoryEntity;
import ru.posts.persistence.entity.AutopubRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.repository.AutopubHistoryRepository;
import ru.posts.persistence.repository.AutopubRuleRepository;
import ru.posts.persistence.repository.ChannelRepository;

@Service
@Profile("!openapi")
public class AutopubRunner {

    private static final Logger log = LoggerFactory.getLogger(AutopubRunner.class);

    private final AutopubRuleRepository rules;
    private final AutopubHistoryRepository history;
    private final ChannelRepository channels;
    private final AutopubContentEngine engine;
    private final AutopubPublisher publisher;
    private final AutopubTokenResolver tokens;

    public AutopubRunner(
            AutopubRuleRepository rules,
            AutopubHistoryRepository history,
            ChannelRepository channels,
            AutopubContentEngine engine,
            AutopubPublisher publisher,
            AutopubTokenResolver tokens) {
        this.rules = rules;
        this.history = history;
        this.channels = channels;
        this.engine = engine;
        this.publisher = publisher;
        this.tokens = tokens;
    }

    public int runDue(Instant now) {
        Instant clock = now == null ? Instant.now() : now;
        List<AutopubRuleEntity> due = rules.findDue(clock);
        int ran = 0;
        for (AutopubRuleEntity rule : due) {
            try {
                runRule(rule.getId(), clock, false);
                ran++;
            } catch (RuntimeException ex) {
                log.warn("Autopub rule {} failed: {}", rule.getId(), ex.getMessage());
            }
        }
        return ran;
    }

    @Transactional
    public AutopubRuleEntity runRule(UUID ruleId, Instant now, boolean manual) {
        Instant clock = now == null ? Instant.now() : now;
        AutopubRuleEntity rule =
                rules.findById(ruleId).orElseThrow(() -> new IllegalArgumentException("Rule not found"));
        if (!manual && !rule.isEnabled()) {
            return rule;
        }
        rule.setLastStatus("running");
        rule.setUpdatedAt(clock);
        rules.save(rule);

        ChannelEntity channel =
                channels.findByIdAndDeletedAtIsNull(rule.getChannelId()).orElse(null);
        try {
            if (channel == null || !"vk".equals(channel.getNetwork())) {
                throw new IllegalStateException("Канал VK недоступен");
            }
            Set<String> used = usedKeys(rule.getId());
            String token = tokens.groupToken(channel);
            AutopubDraft draft = engine.generate(
                    rule.getModuleType(),
                    rule.getConfigJson(),
                    used,
                    rule.getScheduleTimezone(),
                    clock,
                    token,
                    channel.getExternalId(),
                    false);
            if (draft.skip()) {
                record(rule, draft.dedupKey(), "skipped", null, draft.text(), clock);
                finish(rule, clock, "skipped", draft.text());
                return rule;
            }
            if (draft.dedupKey() != null && used.contains(draft.dedupKey())) {
                record(rule, draft.dedupKey(), "skipped", null, "Повтор пропущен", clock);
                finish(rule, clock, "skipped", "Повтор пропущен");
                return rule;
            }
            UUID postId = publisher.publish(channel, rule.getId(), draft);
            record(rule, draft.dedupKey(), "ok", postId.toString(), null, clock);
            finish(rule, clock, "ok", null);
        } catch (RuntimeException ex) {
            record(rule, null, "error", null, ex.getMessage(), clock);
            finish(rule, clock, "error", ex.getMessage());
        }
        return rules.findById(rule.getId()).orElse(rule);
    }

    private Set<String> usedKeys(UUID ruleId) {
        Set<String> used = new HashSet<>();
        for (AutopubHistoryEntity row : history.findTop50ByRuleIdOrderByCreatedAtDesc(ruleId)) {
            if (row.getItemDedupKey() != null && ("ok".equals(row.getStatus()) || "deduped".equals(row.getStatus()))) {
                used.add(row.getItemDedupKey());
            }
        }
        return used;
    }

    private void record(AutopubRuleEntity rule, String dedup, String status, String postId, String error, Instant now) {
        AutopubHistoryEntity row = new AutopubHistoryEntity();
        row.setId(UuidV7.generate());
        row.setRuleId(rule.getId());
        row.setItemDedupKey(dedup);
        row.setStatus(status);
        row.setExternalPostId(postId);
        row.setErrorMessage(error);
        row.setCreatedAt(now);
        history.save(row);
    }

    private void finish(AutopubRuleEntity rule, Instant now, String status, String error) {
        rule.setLastRunAt(now);
        rule.setLastStatus(status);
        rule.setLastError(error);
        rule.setNextRunAt(AutopubSchedule.nextRun(
                rule.getScheduleType(),
                rule.getScheduleTime(),
                rule.getScheduleTimezone(),
                rule.getIntervalMinutes(),
                rule.getConfigJson(),
                now));
        rule.setUpdatedAt(now);
        rules.save(rule);
    }
}
