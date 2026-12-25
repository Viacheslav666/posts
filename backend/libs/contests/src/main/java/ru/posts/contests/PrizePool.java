package ru.posts.contests;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory prize pool used under a contest row lock. Remaining counts never go below zero.
 */
public final class PrizePool {

    private PrizePool() {}

    public static int remainingTotal(List<Map<String, Object>> prizes) {
        int total = 0;
        if (prizes == null) {
            return 0;
        }
        for (Map<String, Object> prize : prizes) {
            total += remainingOf(prize);
        }
        return total;
    }

    public static Optional<Award> awardNext(List<Map<String, Object>> prizes) {
        if (prizes == null || prizes.isEmpty()) {
            return Optional.empty();
        }
        for (int i = 0; i < prizes.size(); i++) {
            Map<String, Object> prize = prizes.get(i);
            int remaining = remainingOf(prize);
            if (remaining <= 0) {
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>(prize);
            copy.put("remaining", remaining - 1);
            prizes.set(i, copy);
            String title = titleOf(copy);
            return Optional.of(new Award(title, remaining - 1, remainingTotal(prizes)));
        }
        return Optional.empty();
    }

    public static List<Map<String, Object>> copyOf(List<Map<String, Object>> prizes) {
        List<Map<String, Object>> copy = new ArrayList<>();
        if (prizes == null) {
            return copy;
        }
        for (Map<String, Object> prize : prizes) {
            copy.add(new LinkedHashMap<>(prize));
        }
        return copy;
    }

    public static int remainingOf(Map<String, Object> prize) {
        if (prize == null) {
            return 0;
        }
        Object remaining = prize.get("remaining");
        if (remaining instanceof Number number) {
            return Math.max(0, number.intValue());
        }
        Object count = prize.get("count");
        if (count instanceof Number number) {
            return Math.max(0, number.intValue());
        }
        return 0;
    }

    public static String titleOf(Map<String, Object> prize) {
        if (prize == null) {
            return "приз";
        }
        Object title = prize.get("title");
        if (title == null) {
            title = prize.get("name");
        }
        if (title == null || title.toString().isBlank()) {
            return "приз";
        }
        return title.toString();
    }

    public record Award(String title, int remainingAfter, int poolRemainingAfter) {}
}
