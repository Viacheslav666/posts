package ru.posts.scheduler.billing;

import java.util.List;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.posts.billing.PaymentReconcileResult;
import ru.posts.billing.PaymentReconcileService;

/**
 * Backup settlement when a YooKassa webhook is missed. YooKassa retries notifications for 24 hours;
 * after that this job is the remaining automatic recovery path.
 */
@Component
public class BillingPaymentReconcileScheduler {

    private static final Logger log = LoggerFactory.getLogger(BillingPaymentReconcileScheduler.class);

    private final JdbcClient jdbc;
    private final PaymentReconcileService reconcileService;
    private final int batchSize;

    public BillingPaymentReconcileScheduler(
            JdbcClient jdbcClient,
            PaymentReconcileService reconcileService,
            @Value("${posts.billing.reconcile-batch-size:100}") int batchSize) {
        this.jdbc = jdbcClient;
        this.reconcileService = reconcileService;
        this.batchSize = batchSize;
    }

    @Scheduled(cron = "${posts.billing.reconcile.cron:0 */2 * * * *}", zone = "Europe/Moscow")
    @SchedulerLock(name = "billingPaymentReconcile", lockAtMostFor = "10m", lockAtLeastFor = "20s")
    public void reconcileStuckPayments() {
        List<UUID> ids = jdbc.sql(
                        """
                        SELECT p.id
                        FROM payments p
                        WHERE p.provider = 'yookassa'
                          AND p.provider_payment_id IS NOT NULL
                          AND p.created_at < now() - interval '30 seconds'
                          AND (
                            p.status = 'pending'
                            OR (
                              p.status = 'succeeded'
                              AND NOT EXISTS (
                                SELECT 1 FROM ledger_entries l
                                WHERE l.kind = 'payment' AND l.ref_id = p.id
                              )
                            )
                          )
                        ORDER BY p.created_at
                        LIMIT :limit
                        """)
                .param("limit", batchSize)
                .query((rs, n) -> rs.getObject("id", UUID.class))
                .list();

        int credited = 0;
        int canceled = 0;
        int waiting = 0;
        int failed = 0;
        for (UUID id : ids) {
            try {
                PaymentReconcileResult result = reconcileService.reconcile(id);
                if (result.credited()) {
                    credited++;
                } else if ("cancelled".equals(result.status()) || "canceled".equals(result.providerStatus())) {
                    canceled++;
                } else {
                    waiting++;
                }
            } catch (RuntimeException ex) {
                failed++;
                log.warn("Payment reconcile failed for {}: {}", id, ex.getMessage());
            }
        }
        if (!ids.isEmpty()) {
            log.info(
                    "Billing payment reconcile: candidates={}, credited={}, canceled={}, waiting={}, failed={}",
                    ids.size(),
                    credited,
                    canceled,
                    waiting,
                    failed);
        }
    }
}
