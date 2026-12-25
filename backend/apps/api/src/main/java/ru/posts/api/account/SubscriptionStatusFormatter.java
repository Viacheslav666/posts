package ru.posts.api.account;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Compact sidebar / cabinet subscription labels. Never emits NaN or empty dates. */
public final class SubscriptionStatusFormatter {

    public static final ZoneId MSK = ZoneId.of("Europe/Moscow");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private SubscriptionStatusFormatter() {}

    public record Status(String kind, String label, LocalDate paidUntil, Integer daysRemaining, boolean unlimited) {}

    public static Status resolve(
            boolean serviceAdmin,
            String billingStatus,
            long balanceKopecks,
            long priceDayKopecks,
            Integer daysRemaining,
            LocalDate today) {
        LocalDate day = today == null ? LocalDate.now(MSK) : today;
        if (serviceAdmin) {
            return new Status("admin", "Безлимит (админ)", null, null, true);
        }
        if ("trial".equals(billingStatus)) {
            return new Status("trial", "Тестовый режим", null, safeDays(daysRemaining), false);
        }
        if (priceDayKopecks <= 0) {
            return new Status("free", "Бесплатный тариф", null, null, false);
        }
        if (balanceKopecks <= 0 || "frozen".equals(billingStatus)) {
            return new Status("expired", "Подписка истекла", null, 0, false);
        }
        int days = safeDays(daysRemaining);
        if (days <= 0) {
            days = (int) Math.max(0L, balanceKopecks / priceDayKopecks);
        }
        if (days <= 0) {
            return new Status("expired", "Подписка истекла", null, 0, false);
        }
        LocalDate paidUntil = day.plusDays(days);
        return new Status("paid", "Подписка до " + DATE.format(paidUntil), paidUntil, days, false);
    }

    private static int safeDays(Integer daysRemaining) {
        if (daysRemaining == null || daysRemaining < 0) {
            return 0;
        }
        return daysRemaining;
    }
}
