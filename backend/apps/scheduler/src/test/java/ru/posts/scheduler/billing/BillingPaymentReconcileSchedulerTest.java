package ru.posts.scheduler.billing;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import ru.posts.billing.PaymentReconcileResult;
import ru.posts.billing.PaymentReconcileService;
import ru.posts.common.uuid.UuidV7;

@ExtendWith(MockitoExtension.class)
class BillingPaymentReconcileSchedulerTest {

    @Mock
    JdbcClient jdbc;

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    JdbcClient.StatementSpec statement;

    @Mock
    PaymentReconcileService reconcileService;

    @Test
    void succeededWithoutLedgerIsReconciled() {
        UUID paymentId = UuidV7.generate();
        when(jdbc.sql(org.mockito.ArgumentMatchers.anyString())).thenReturn(statement);
        when(statement
                        .param("limit", 10)
                        .query(org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<UUID>>any())
                        .list())
                .thenReturn(List.of(paymentId));
        when(reconcileService.reconcile(paymentId))
                .thenReturn(new PaymentReconcileResult(
                        paymentId, UuidV7.generate(), "succeeded", "succeeded", true, 50_000L, 50_000L));

        BillingPaymentReconcileScheduler scheduler = new BillingPaymentReconcileScheduler(jdbc, reconcileService, 10);
        scheduler.reconcileStuckPayments();

        verify(reconcileService).reconcile(paymentId);
    }
}
