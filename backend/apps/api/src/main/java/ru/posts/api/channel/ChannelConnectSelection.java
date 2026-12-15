package ru.posts.api.channel;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Splits a bulk connect into channels that already exist (reconnect, free) and new ones that fit
 * the remaining tariff slots.
 */
public final class ChannelConnectSelection {

    private ChannelConnectSelection() {}

    public record Outcome<T>(
            List<T> accepted, int created, int refreshed, int skipped, String notice, List<T> skippedTargets) {}

    public static <T> Outcome<T> select(
            List<T> adminTargets,
            java.util.function.Function<T, String> externalId,
            Set<String> alreadyConnected,
            int remainingSlots,
            int planLimit) {
        List<T> existing = new ArrayList<>();
        List<T> fresh = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (T target : adminTargets) {
            String id = externalId.apply(target);
            if (id == null || !seen.add(id)) {
                continue;
            }
            if (alreadyConnected.contains(id)) {
                existing.add(target);
            } else {
                fresh.add(target);
            }
        }
        int slots = Math.max(remainingSlots, 0);
        int take = Math.min(fresh.size(), slots);
        List<T> accepted = new ArrayList<>(existing.size() + take);
        accepted.addAll(existing);
        accepted.addAll(fresh.subList(0, take));
        int skipped = fresh.size() - take;
        String notice = null;
        if (skipped > 0) {
            notice = "Подключено новых сообществ: "
                    + take
                    + " из "
                    + fresh.size()
                    + ". Лимит тарифа "
                    + planLimit
                    + ". Уже подключённые обновлены: "
                    + existing.size()
                    + ". Остальные можно подключить после смены тарифа.";
        }
        return new Outcome<>(
                accepted, take, existing.size(), skipped, notice, List.copyOf(fresh.subList(take, fresh.size())));
    }
}
