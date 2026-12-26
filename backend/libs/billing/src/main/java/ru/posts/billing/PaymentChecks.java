package ru.posts.billing;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import ru.posts.persistence.entity.PaymentEntity;
import ru.posts.yookassa.PaymentResponse;
import ru.posts.yookassa.YooKassaException;

/** Strict provider checks before a payment can credit a wallet. */
public final class PaymentChecks {

    private PaymentChecks() {}

    public static boolean isSucceededAndPaid(PaymentResponse verified) {
        return verified != null && "succeeded".equals(verified.status()) && Boolean.TRUE.equals(verified.paid());
    }

    public static boolean isCanceled(PaymentResponse verified) {
        if (verified == null || verified.status() == null) {
            return false;
        }
        return "canceled".equals(verified.status()) || "cancelled".equals(verified.status());
    }

    public static boolean isWaiting(PaymentResponse verified) {
        if (verified == null || verified.status() == null) {
            return true;
        }
        return "pending".equals(verified.status()) || "waiting_for_capture".equals(verified.status());
    }

    public static void requireSucceededAndPaid(PaymentResponse verified) {
        if (!isSucceededAndPaid(verified)) {
            String status = verified == null ? "missing" : String.valueOf(verified.status());
            Boolean paid = verified == null ? null : verified.paid();
            throw new YooKassaException("Provider payment not succeeded: status=" + status + " paid=" + paid);
        }
    }

    public static void requireMatchesStoredPayment(
            PaymentEntity payment, PaymentResponse verified, String expectedShopId) {
        if (payment == null) {
            throw new YooKassaException("Stored payment is required for settlement");
        }
        if (verified == null || verified.id() == null || !verified.id().equals(payment.getProviderPaymentId())) {
            throw new YooKassaException("Provider payment id does not match stored payment");
        }
        if (verified.amount() == null
                || verified.amount().value() == null
                || verified.amount().value().isBlank()) {
            throw new YooKassaException("Provider payment amount is missing");
        }
        long providerKopecks =
                MoneyKopecks.toKopecks(new BigDecimal(verified.amount().value()));
        long storedKopecks = payment.getAmountKopecks() > 0
                ? payment.getAmountKopecks()
                : MoneyKopecks.toKopecks(payment.getAmount());
        if (storedKopecks <= 0 || providerKopecks != storedKopecks) {
            throw new YooKassaException("Provider payment amount does not match stored payment");
        }
        String providerCurrency = verified.amount().currency() == null
                ? ""
                : verified.amount().currency().trim();
        String storedCurrency =
                payment.getCurrency() == null ? "RUB" : payment.getCurrency().trim();
        if (providerCurrency.isBlank() || !providerCurrency.equalsIgnoreCase(storedCurrency)) {
            throw new YooKassaException("Provider payment currency does not match stored payment");
        }
        UUID metadataWorkspace = workspaceFromMetadata(verified.metadata());
        if (metadataWorkspace != null && !metadataWorkspace.equals(payment.getWorkspaceId())) {
            throw new YooKassaException("Provider payment workspace does not match stored payment");
        }
        if (verified.recipient() != null
                && verified.recipient().accountId() != null
                && !verified.recipient().accountId().isBlank()
                && expectedShopId != null
                && !expectedShopId.isBlank()
                && !expectedShopId.equals(verified.recipient().accountId())) {
            throw new YooKassaException("Provider payment recipient does not match shop");
        }
    }

    public static UUID workspaceFromMetadata(Map<String, String> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        UUID workspaceId = parseUuid(metadata.get("workspaceId"));
        if (workspaceId == null) {
            workspaceId = parseUuid(metadata.get("workspace_id"));
        }
        return workspaceId;
    }

    static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
