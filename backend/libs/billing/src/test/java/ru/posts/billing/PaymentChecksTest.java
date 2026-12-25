package ru.posts.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.PaymentEntity;
import ru.posts.yookassa.Amount;
import ru.posts.yookassa.PaymentResponse;
import ru.posts.yookassa.Recipient;
import ru.posts.yookassa.YooKassaException;

class PaymentChecksTest {

    @Test
    void succeededRequiresBothStatusAndPaid() {
        assertThat(PaymentChecks.isSucceededAndPaid(response("succeeded", true, "500.00", "RUB", null)))
                .isTrue();
        assertThat(PaymentChecks.isSucceededAndPaid(response("waiting_for_capture", true, "500.00", "RUB", null)))
                .isFalse();
        assertThat(PaymentChecks.isSucceededAndPaid(response("succeeded", false, "500.00", "RUB", null)))
                .isFalse();
        assertThat(PaymentChecks.isSucceededAndPaid(response("pending", true, "500.00", "RUB", null)))
                .isFalse();
    }

    @Test
    void waitingForCaptureIsNotCredited() {
        assertThatThrownBy(() -> PaymentChecks.requireSucceededAndPaid(
                        response("waiting_for_capture", true, "500.00", "RUB", null)))
                .isInstanceOf(YooKassaException.class)
                .hasMessageContaining("waiting_for_capture");
    }

    @Test
    void amountCurrencyWorkspaceAndRecipientMustMatch() {
        PaymentEntity payment = storedPayment();
        PaymentChecks.requireMatchesStoredPayment(
                payment, response("succeeded", true, "500.00", "RUB", payment.getWorkspaceId()), "shop-1");

        assertThatThrownBy(() -> PaymentChecks.requireMatchesStoredPayment(
                        payment, response("succeeded", true, "100.00", "RUB", payment.getWorkspaceId()), "shop-1"))
                .isInstanceOf(YooKassaException.class)
                .hasMessageContaining("amount");
        assertThatThrownBy(() -> PaymentChecks.requireMatchesStoredPayment(
                        payment, response("succeeded", true, "500.00", "USD", payment.getWorkspaceId()), "shop-1"))
                .isInstanceOf(YooKassaException.class)
                .hasMessageContaining("currency");
        assertThatThrownBy(() -> PaymentChecks.requireMatchesStoredPayment(
                        payment, response("succeeded", true, "500.00", "RUB", UuidV7.generate()), "shop-1"))
                .isInstanceOf(YooKassaException.class)
                .hasMessageContaining("workspace");

        PaymentResponse wrongShop = new PaymentResponse(
                payment.getProviderPaymentId(),
                "succeeded",
                true,
                new Amount("500.00", "RUB"),
                null,
                null,
                Map.of("workspaceId", payment.getWorkspaceId().toString()),
                null,
                new Recipient("other-shop", "gw"));
        assertThatThrownBy(() -> PaymentChecks.requireMatchesStoredPayment(payment, wrongShop, "shop-1"))
                .isInstanceOf(YooKassaException.class)
                .hasMessageContaining("recipient");
    }

    private static PaymentEntity storedPayment() {
        PaymentEntity payment = new PaymentEntity();
        payment.setId(UuidV7.generate());
        payment.setWorkspaceId(UuidV7.generate());
        payment.setProviderPaymentId("yoo-1");
        payment.setAmount(new BigDecimal("500.00"));
        payment.setAmountKopecks(50_000L);
        payment.setCurrency("RUB");
        payment.setStatus("pending");
        return payment;
    }

    private static PaymentResponse response(
            String status, boolean paid, String amount, String currency, UUID workspaceId) {
        Map<String, String> metadata = workspaceId == null ? Map.of() : Map.of("workspaceId", workspaceId.toString());
        return new PaymentResponse(
                "yoo-1",
                status,
                paid,
                new Amount(amount, currency),
                null,
                null,
                metadata,
                null,
                new Recipient("shop-1", "gw"));
    }
}
