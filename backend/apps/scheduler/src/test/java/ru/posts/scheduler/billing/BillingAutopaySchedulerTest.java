package ru.posts.scheduler.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import ru.posts.billing.PaymentReconcileService;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.PaymentEntity;
import ru.posts.persistence.repository.PaymentRepository;
import ru.posts.yookassa.YooKassaClient;
import ru.posts.yookassa.YooKassaProperties;

@ExtendWith(MockitoExtension.class)
class BillingAutopaySchedulerTest {

    @Mock
    JdbcClient jdbc;

    @Mock
    YooKassaClient yooKassaClient;

    @Mock
    PaymentRepository paymentRepository;

    @Mock
    PaymentReconcileService reconcileService;

    BillingAutopayScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new BillingAutopayScheduler(
                jdbc, yooKassaClient, new YooKassaProperties(), paymentRepository, reconcileService, 10);
    }

    @Test
    void existingAutopayPaymentIsReconciledInsteadOfSkipped() {
        UUID workspaceId = UuidV7.generate();
        PaymentEntity existing = new PaymentEntity();
        existing.setId(UuidV7.generate());
        existing.setWorkspaceId(workspaceId);
        existing.setStatus("succeeded");
        existing.setProviderPaymentId("yoo-autopay-1");
        String key = "autopay:" + workspaceId + ":" + LocalDate.of(2026, 12, 25);
        when(paymentRepository.findByIdempotenceKey(key)).thenReturn(Optional.of(existing));

        boolean ok = scheduler.charge(
                new BillingAutopayScheduler.AutopayRow(workspaceId, 10_000L, 50_000L, "pm-saved", 0L, "a@b.c"),
                LocalDate.of(2026, 12, 25));

        assertThat(ok).isTrue();
        verify(reconcileService).reconcile(existing);
        verify(yooKassaClient, never()).createRecurringPayment(any(), any(), any(), any(), any(), any());
    }
}
