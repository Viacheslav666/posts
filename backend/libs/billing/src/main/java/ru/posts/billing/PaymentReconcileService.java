package ru.posts.billing;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.entity.PaymentEntity;
import ru.posts.persistence.jdbc.WalletLedgerJdbc;
import ru.posts.persistence.repository.PaymentRepository;
import ru.posts.yookassa.PaymentResponse;
import ru.posts.yookassa.YooKassaClient;
import ru.posts.yookassa.YooKassaException;

/**
 * Fetches the live YooKassa payment and settles it through {@link BillingPaymentProcessor}.
 *
 * <p>{@code succeeded + paid} credits the wallet idempotently. {@code canceled} records cancellation.
 * {@code pending} and {@code waiting_for_capture} stay unpaid.
 */
@Service
@Profile("!openapi")
public class PaymentReconcileService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconcileService.class);

    private final PaymentRepository paymentRepository;
    private final YooKassaClient yooKassaClient;
    private final BillingPaymentProcessor paymentProcessor;
    private final WalletLedgerJdbc walletLedgerJdbc;

    public PaymentReconcileService(
            PaymentRepository paymentRepository,
            YooKassaClient yooKassaClient,
            BillingPaymentProcessor paymentProcessor,
            WalletLedgerJdbc walletLedgerJdbc) {
        this.paymentRepository = paymentRepository;
        this.yooKassaClient = yooKassaClient;
        this.paymentProcessor = paymentProcessor;
        this.walletLedgerJdbc = walletLedgerJdbc;
    }

    @Transactional
    public PaymentReconcileResult reconcile(UUID paymentId) {
        PaymentEntity payment = paymentRepository
                .findById(paymentId)
                .orElseThrow(() -> new YooKassaException("Payment not found: " + paymentId));
        return reconcile(payment);
    }

    @Transactional
    public PaymentReconcileResult reconcile(PaymentEntity payment) {
        if (payment.getProviderPaymentId() == null
                || payment.getProviderPaymentId().isBlank()) {
            throw new YooKassaException("Payment has no provider id: " + payment.getId());
        }
        PaymentResponse verified = yooKassaClient.getPayment(payment.getProviderPaymentId());
        if (PaymentChecks.isSucceededAndPaid(verified)) {
            paymentProcessor.onPaymentSucceeded(verified);
        } else if (PaymentChecks.isCanceled(verified)) {
            paymentProcessor.onPaymentCanceled(verified);
        } else {
            log.info(
                    "Payment {} still waiting: provider status={} paid={}",
                    payment.getId(),
                    verified.status(),
                    verified.paid());
        }
        PaymentEntity fresh = paymentRepository.findById(payment.getId()).orElse(payment);
        boolean credited = walletLedgerJdbc.hasPaymentCredit(fresh.getId());
        long balance = walletLedgerJdbc
                .find(fresh.getWorkspaceId())
                .map(WalletLedgerJdbc.WalletSnapshot::balanceKopecks)
                .orElse(0L);
        return new PaymentReconcileResult(
                fresh.getId(),
                fresh.getWorkspaceId(),
                fresh.getStatus(),
                verified.status(),
                credited,
                fresh.getAmountKopecks(),
                balance);
    }
}
