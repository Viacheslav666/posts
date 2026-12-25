package ru.posts.api.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class SubscriptionStatusFormatterTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);

    @Test
    void adminIsUnlimited() {
        var status = SubscriptionStatusFormatter.resolve(true, "frozen", 0, 2700, 0, TODAY);
        assertThat(status.label()).isEqualTo("Безлимит (админ)");
        assertThat(status.unlimited()).isTrue();
    }

    @Test
    void trialLabel() {
        var status = SubscriptionStatusFormatter.resolve(false, "trial", 0, 2700, 5, TODAY);
        assertThat(status.label()).isEqualTo("Тестовый режим");
    }

    @Test
    void paidUntilUsesBalanceOverDailyPrice() {
        var status = SubscriptionStatusFormatter.resolve(false, "active", 5400, 2700, 2, TODAY);
        assertThat(status.label()).isEqualTo("Подписка до 27.12.2026");
        assertThat(status.paidUntil()).isEqualTo(LocalDate.of(2026, 12, 27));
    }

    @Test
    void zeroBalanceAndFreePlanStaySafe() {
        var zero = SubscriptionStatusFormatter.resolve(false, "active", 0, 2700, 0, TODAY);
        assertThat(zero.label()).isEqualTo("Подписка истекла");
        assertThat(zero.label()).doesNotContain("NaN");

        var free = SubscriptionStatusFormatter.resolve(false, "active", 0, 0, null, TODAY);
        assertThat(free.label()).isEqualTo("Бесплатный тариф");
        assertThat(free.label()).doesNotContain("NaN");
    }
}
