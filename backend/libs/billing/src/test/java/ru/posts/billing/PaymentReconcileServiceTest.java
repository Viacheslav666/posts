package ru.posts.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.PaymentEntity;
import ru.posts.persistence.jdbc.WalletLedgerJdbc;
import ru.posts.persistence.repository.PaymentRepository;
import ru.posts.yookassa.Amount;
import ru.posts.yookassa.PaymentResponse;
import ru.posts.yookassa.YooKassaClient;

@ExtendWith(MockitoExtension.class)
class PaymentReconcileServiceTest {

    @Mock
    PaymentRepository paymentRepository;

    @Mock
    YooKassaClient yooKassaClient;

    @Mock
    BillingPaymentProcessor paymentProcessor;

    @Mock
    WalletLedgerJdbc walletLedgerJdbc;

    PaymentReconcileService service;

    @BeforeEach
    void setUp() {
        service = new PaymentReconcileService(paymentRepository, yooKassaClient, paymentProcessor, walletLedgerJdbc);
    }

    @Test
    void succeededPaidCreditsThroughProcessor() {
        PaymentEntity payment = pending();
        when(paymentRepository.findById(payment.getId())).thenReturn(Optional.of(payment));
        when(yooKassaClient.getPayment(payment.getProviderPaymentId()))
                .thenReturn(provider(payment, "succeeded", true));
        when(walletLedgerJdbc.hasPaymentCredit(payment.getId())).thenReturn(true);
        when(walletLedgerJdbc.find(payment.getWorkspaceId()))
                .thenReturn(
                        Optional.of(new WalletLedgerJdbc.WalletSnapshot(payment.getWorkspaceId(), 50_000L, 0L, 1L)));

        PaymentReconcileResult result = service.reconcile(payment);

        verify(paymentProcessor).onPaymentSucceeded(any());
        verify(paymentProcessor, never()).onPaymentCanceled(any());
        assertThat(result.credited()).isTrue();
        assertThat(result.balanceKopecks()).isEqualTo(50_000L);
    }

    @Test
    void waitingForCaptureDoesNotCredit() {
        PaymentEntity payment = pending();
        when(paymentRepository.findById(payment.getId())).thenReturn(Optional.of(payment));
        when(yooKassaClient.getPayment(payment.getProviderPaymentId()))
                .thenReturn(provider(payment, "waiting_for_capture", true));
        when(walletLedgerJdbc.hasPaymentCredit(payment.getId())).thenReturn(false);
        when(walletLedgerJdbc.find(payment.getWorkspaceId())).thenReturn(Optional.empty());

        PaymentReconcileResult result = service.reconcile(payment);

        verify(paymentProcessor, never()).onPaymentSucceeded(any());
        verify(paymentProcessor, never()).onPaymentCanceled(any());
        assertThat(result.credited()).isFalse();
        assertThat(result.status()).isEqualTo("pending");
    }

    @Test
    void canceledPaymentIsRecorded() {
        PaymentEntity payment = pending();
        when(paymentRepository.findById(payment.getId())).thenReturn(Optional.of(payment));
        when(yooKassaClient.getPayment(payment.getProviderPaymentId()))
                .thenReturn(provider(payment, "canceled", false));
        when(walletLedgerJdbc.hasPaymentCredit(payment.getId())).thenReturn(false);
        when(walletLedgerJdbc.find(payment.getWorkspaceId())).thenReturn(Optional.empty());
        org.mockito.Mockito.doAnswer(invocation -> {
                    payment.setStatus("cancelled");
                    return null;
                })
                .when(paymentProcessor)
                .onPaymentCanceled(any());

        PaymentReconcileResult result = service.reconcile(payment);

        verify(paymentProcessor).onPaymentCanceled(any());
        verify(paymentProcessor, never()).onPaymentSucceeded(any());
        assertThat(result.status()).isEqualTo("cancelled");
        assertThat(result.credited()).isFalse();
    }

    private static PaymentEntity pending() {
        PaymentEntity payment = new PaymentEntity();
        payment.setId(UuidV7.generate());
        payment.setWorkspaceId(UuidV7.generate());
        payment.setProvider("yookassa");
        payment.setProviderPaymentId("yoo-reconcile-1");
        payment.setAmount(new BigDecimal("500.00"));
        payment.setAmountKopecks(50_000L);
        payment.setCurrency("RUB");
        payment.setStatus("pending");
        payment.setPurpose("topup");
        return payment;
    }

    private static PaymentResponse provider(PaymentEntity payment, String status, boolean paid) {
        return new PaymentResponse(
                payment.getProviderPaymentId(), status, paid, new Amount("500.00", "RUB"), null, null, null, null);
    }
}
