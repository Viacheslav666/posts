package ru.posts.grabber.schedule;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ru.posts.grabber.config.GrabberConfigSupport;
import ru.posts.grabber.target.GrabberDailyWindow;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.GrabberItemEntity;

/**
 * Loads account history and asks {@link SafeAutoSchedulePlanner} where the next grabber post of a
 * rule in safe auto-scheduling mode goes: one target group and one time slot.
 */
@Component
@Profile("!openapi")
public class SafeAutoScheduleService {

    public static final String CONFIG_KEY = "safe_auto_schedule";

    private static final String ACTIVE_STATES = "('pending', 'queued', 'in_progress', 'succeeded', 'failed_retryable',"
            + " 'waiting_for_channel', 'waiting_permissions')";

    private final JdbcClient jdbc;
    private Random random = ThreadLocalRandom.current();

    public SafeAutoScheduleService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void setRandom(Random random) {
        this.random = random;
    }

    public static boolean enabled(Map<String, Object> config) {
        Object raw = GrabberConfigSupport.schedule(config).get(CONFIG_KEY);
        return GrabberConfigSupport.bool(raw, false);
    }

    public record Plan(UUID groupId, Instant at) {}

    /**
     * Plans the next post for {@code item}. Returns {@code null} when none of the candidate groups
     * can take it now.
     */
    public Plan plan(AutomationRuleEntity rule, GrabberItemEntity item, List<ChannelEntity> candidates, Instant now) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        Map<UUID, List<ChannelEntity>> accounts = new java.util.LinkedHashMap<>();
        for (ChannelEntity channel : candidates) {
            if (channel.getSocialAccountId() != null) {
                accounts.computeIfAbsent(channel.getSocialAccountId(), ignored -> new ArrayList<>())
                        .add(channel);
            }
        }
        Plan best = null;
        for (List<ChannelEntity> group : accounts.values()) {
            Plan candidate = planAccount(rule, item, group, now);
            if (candidate != null && (best == null || candidate.at().isBefore(best.at()))) best = candidate;
        }
        return best;
    }

    // Invoked after media preparation, in the same transaction that inserts the publication.
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Plan reserve(AutomationRuleEntity rule, GrabberItemEntity item, ChannelEntity channel, Instant earliest) {
        UUID account = channel.getSocialAccountId();
        if (account == null) return null;
        var locked = jdbc.sql(
                        """
                SELECT a.id FROM social_accounts a JOIN channels c ON c.social_account_id = a.id
                WHERE c.id = :channel AND a.id = :account AND c.workspace_id = :workspace
                  AND c.status = 'active' AND c.deleted_at IS NULL FOR UPDATE OF a
                """)
                .param("channel", channel.getId())
                .param("account", account)
                .param("workspace", rule.getWorkspaceId())
                .query(UUID.class)
                .optional();
        if (locked.isEmpty()) return null;
        return planAccount(rule, item, List.of(channel), earliest);
    }

    private Plan planAccount(
            AutomationRuleEntity rule, GrabberItemEntity item, List<ChannelEntity> candidates, Instant now) {
        Map<String, Object> config = rule.getConfig();
        ZoneId zone = GrabberDailyWindow.zone(config);

        UUID account = candidates.getFirst().getSocialAccountId();
        List<UUID> scopeChannels = jdbc.sql("select id from channels where social_account_id = :account")
                .param("account", account)
                .query(UUID.class)
                .list();
        if (scopeChannels.isEmpty()) return null;

        Set<UUID> claimedByOthers = new HashSet<>(jdbc.sql("select target_channel_id from grabber_item_targets"
                        + " where workspace_id = :ws and content_hash = :hash and item_id <> :item")
                .param("ws", rule.getWorkspaceId())
                .param("hash", item.getContentHash())
                .param("item", item.getId())
                .query(UUID.class)
                .list());

        List<UUID> candidateIds = candidates.stream().map(ChannelEntity::getId).toList();
        Map<UUID, Instant> lastByGroup = new HashMap<>();
        jdbc.sql("select channel_id, max(coalesce(published_at, run_at)) as last_at from publications"
                        + " where channel_id in (:channels) and state in " + ACTIVE_STATES
                        + " group by channel_id")
                .param("channels", candidateIds)
                .query((rs, n) -> {
                    Timestamp ts = rs.getTimestamp("last_at");
                    if (ts != null) {
                        lastByGroup.put(rs.getObject("channel_id", UUID.class), ts.toInstant());
                    }
                    return 0;
                })
                .list();

        List<SafeAutoSchedulePlanner.Group> groups = new ArrayList<>();
        for (ChannelEntity c : candidates) {
            boolean ready = "active".equals(c.getStatus()) && !claimedByOthers.contains(c.getId());
            groups.add(new SafeAutoSchedulePlanner.Group(c.getId(), lastByGroup.get(c.getId()), ready));
        }

        Instant lookback = now.minusSeconds(2 * 86400L);
        Map<LocalDate, Integer> dayLoads = new HashMap<>();
        Map<UUID, Map<LocalDate, Integer>> groupDayLoads = new HashMap<>();
        Instant[] lastSlot = new Instant[1];
        jdbc.sql(
                        """
                        SELECT channel_id, slot_at FROM (
                            SELECT p.channel_id, greatest(
                                coalesce(p.published_at, p.next_attempt_at, p.run_at),
                                CASE WHEN v.options->>'vkPublishDate' ~ '^[0-9]{1,11}$'
                                     THEN to_timestamp((v.options->>'vkPublishDate')::bigint) END
                            ) AS slot_at
                            FROM publications p
                            JOIN posts po ON po.id = p.post_id
                            LEFT JOIN post_variants v ON v.id = p.variant_id
                            WHERE p.channel_id IN (:channels) AND po.source_type IN ('grabber', 'rss')
                              AND p.state IN %s
                        ) history WHERE slot_at >= :from
                        """
                                .formatted(ACTIVE_STATES))
                .param("channels", scopeChannels)
                .param("from", Timestamp.from(lookback))
                .query((rs, n) -> {
                    Instant at = rs.getTimestamp("slot_at").toInstant();
                    UUID channel = rs.getObject("channel_id", UUID.class);
                    LocalDate day = at.atZone(zone).toLocalDate();
                    dayLoads.merge(day, 1, Integer::sum);
                    groupDayLoads
                            .computeIfAbsent(channel, ignored -> new HashMap<>())
                            .merge(day, 1, Integer::sum);
                    if (lastSlot[0] == null || at.isAfter(lastSlot[0])) {
                        lastSlot[0] = at;
                    }
                    return 0;
                })
                .list();

        Instant pausedUntil = jdbc.sql(
                        "select publish_paused_until from social_accounts where id = :account and publish_paused_until is not null")
                .param("account", account)
                .query((rs, n) -> rs.getTimestamp(1).toInstant())
                .optional()
                .orElse(null);

        SafeAutoSchedulePlanner.AccountState state =
                new SafeAutoSchedulePlanner.AccountState(lastSlot[0], pausedUntil, dayLoads, groupDayLoads);
        SafeAutoSchedulePlanner.Decision decision = SafeAutoSchedulePlanner.planOne(
                groups,
                state,
                now,
                zone,
                SafeAutoSchedulePlanner.DAILY_BUDGET,
                random,
                cursor -> WorkingWindow.isOpen(config, cursor) ? cursor : WorkingWindow.nextOpen(config, cursor));
        return decision == null ? null : new Plan(decision.groupId(), decision.at());
    }

    /** Donor (source) of the latest planned grabber post of the rule, for interleaving. */
    public String lastDonor(UUID ruleId) {
        List<String> rows = jdbc.sql("select source_id from grabber_items where rule_id = :rule"
                        + " and status in ('scheduled', 'published') order by updated_at desc limit 1")
                .param("rule", ruleId)
                .query(String.class)
                .list();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public record Pause(Instant until, String reason) {}

    /** Longest active safe-scheduling pause among the accounts of the rule's target groups. */
    public Pause activePause(AutomationRuleEntity rule, Instant now) {
        List<UUID> channels = rule.getTargetChannelIds();
        if (channels.isEmpty() || !enabled(rule.getConfig())) {
            return null;
        }
        List<Pause> rows = jdbc.sql(
                        """
                        SELECT a.publish_paused_until, a.publish_pause_reason
                        FROM social_accounts a
                        WHERE a.workspace_id = :ws
                          AND a.id IN (
                              SELECT c.social_account_id FROM channels c
                              WHERE c.workspace_id = :ws AND c.id IN (:channels)
                          )
                          AND a.publish_paused_until > :now
                        ORDER BY a.publish_paused_until DESC
                        LIMIT 1
                        """)
                .param("ws", rule.getWorkspaceId())
                .param("channels", channels)
                .param("now", Timestamp.from(now))
                .query((rs, n) -> {
                    Instant until = rs.getTimestamp("publish_paused_until").toInstant();
                    return new Pause(
                            until,
                            pauseMessage(
                                    rs.getString("publish_pause_reason"),
                                    until,
                                    GrabberDailyWindow.zone(rule.getConfig())));
                })
                .list();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    static String pauseMessage(String reason, Instant until, ZoneId zone) {
        String code = reason != null && reason.startsWith("vk_error_") ? reason.substring("vk_error_".length()) : "";
        String label =
                switch (code) {
                    case "9" -> "Flood control";
                    case "14" -> "Captcha needed";
                    case "29" -> "Rate limit reached";
                    default -> "Unknown error";
                };
        String stamp = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                .withZone(zone)
                .format(until);
        return "Приостановлено из-за ошибки VK API"
                + (code.isEmpty() ? "" : " #" + code)
                + " «"
                + label
                + "» до "
                + stamp;
    }
}
