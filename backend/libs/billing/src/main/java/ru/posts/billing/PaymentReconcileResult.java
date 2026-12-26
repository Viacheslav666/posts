package ru.posts.billing;

import java.util.UUID;

public record PaymentReconcileResult(
        UUID paymentId,
        UUID workspaceId,
        String status,
        String providerStatus,
        boolean credited,
        long amountKopecks,
        long balanceKopecks) {}
