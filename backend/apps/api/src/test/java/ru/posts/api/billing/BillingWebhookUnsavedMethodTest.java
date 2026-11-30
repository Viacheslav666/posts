package ru.posts.api.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.AutopaySettingsEntity;
import ru.posts.persistence.entity.BillingWebhookInboxEntity;
import ru.posts.persistence.entity.PaymentEntity;
import ru.posts.persistence.entity.PlanEntity;
import ru.posts.persistence.entity.SubscriptionEntity;
import ru.posts.persistence.entity.WorkspaceEntity;
import ru.posts.persistence.repository.AutopaySettingsRepository;
import ru.posts.persistence.repository.BillingWebhookInboxRepository;
import ru.posts.persistence.repository.InvoiceRepository;
import ru.posts.persistence.repository.PaymentRepository;
import ru.posts.persistence.repository.PlanRepository;
import ru.posts.persistence.repository.PromoCodeRepository;
import ru.posts.persistence.repository.PromoRedemptionRepository;
import ru.posts.persistence.repository.SubscriptionRepository;
import ru.posts.persistence.repository.WorkspaceRepository;
import ru.posts.yookassa.Amount;
import ru.posts.yookassa.PaymentMethod;
import ru.posts.yookassa.PaymentResponse;
import ru.posts.yookassa.YooKassaClient;

@ExtendWith(MockitoExtension.class)
class BillingWebhookUnsavedMethodTest {

    @Mock
    PaymentRepository paymentRepository;

    @Mock
    SubscriptionRepository subscriptionRepository;

    @Mock
    WorkspaceRepository workspaceRepository;

    @Mock
    PlanRepository planRepository;

    @Mock
    InvoiceRepository invoiceRepository;

    @Mock
    PromoCodeRepository promoCodeRepository;

    @Mock
    PromoRedemptionRepository promoRedemptionRepository;

    @Mock
    AutopaySettingsRepository autopaySettingsRepository;

    @Mock
    BillingFreezeService freezeService;

    @Mock
    WalletLedgerService walletLedgerService;

    @Mock
    BillingWebhookInboxRepository inboxRepository;

    @Mock
    YooKassaClient yooKassaClient;

    BillingPaymentProcessor paymentProcessor;
    BillingWebhookProcessor webhookProcessor;

    @BeforeEach
    void setUp() {
        BillingProperties properties = new BillingProperties();
        paymentProcessor = new BillingPaymentProcessor(
                paymentRepository,
                subscriptionRepository,
                workspaceRepository,
                planRepository,
                invoiceRepository,
                promoCodeRepository,
                promoRedemptionRepository,
                autopaySettingsRepository,
                freezeService,
                walletLedgerService,
                properties);
        webhookProcessor = new BillingWebhookProcessor(inboxRepository, yooKassaClient, paymentProcessor);
    }

    static Stream<PaymentMethod> unsavedMethods() {
        return Stream.of(
                null,
                new PaymentMethod("bank_card", "pm-unsaved", false),
                new PaymentMethod("bank_card", "pm-flag-absent", null),
                new PaymentMethod("bank_card", "  ", true));
    }

    @ParameterizedTest
    @MethodSource("unsavedMethods")
    void paymentSucceededWithoutSavedMethodCreditsTopup(PaymentMethod method) {
        UUID workspaceId = UuidV7.generate();
        PaymentEntity payment = pendingTopup(workspaceId);
        WorkspaceEntity workspace = balanceWorkspace(workspaceId);
        stubPayment(payment, workspace);

        PaymentResponse verified = response(payment.getProviderPaymentId(), method);

        assertThatCode(() -> paymentProcessor.onPaymentSucceeded(verified)).doesNotThrowAnyException();

        assertThat(payment.getStatus()).isEqualTo("succeeded");
        assertThat(payment.getMetadata()).doesNotContainKey("payment_method_id");
        verify(walletLedgerService)
                .credit(
                        org.mockito.ArgumentMatchers.eq(workspaceId),
                        org.mockito.ArgumentMatchers.eq(50_000L),
                        org.mockito.ArgumentMatchers.eq("payment"),
                        org.mockito.ArgumentMatchers.eq(false),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.eq(payment.getId()),
                        org.mockito.ArgumentMatchers.anyString());
        verify(autopaySettingsRepository, never()).save(any());
        verify(freezeService).unfreeze(workspaceId);
    }

    @ParameterizedTest
    @MethodSource("unsavedMethods")
    void webhookInboxSucceedsWhenProviderMethodIsNotSaved(PaymentMethod method) {
        UUID inboxId = UuidV7.generate();
        BillingWebhookInboxEntity inbox = new BillingWebhookInboxEntity();
        inbox.setId(inboxId);
        inbox.setStatus("pending");
        inbox.setEventType("payment.succeeded");
        inbox.setProviderPaymentId("yoo-unsaved-1");
        when(inboxRepository.findById(inboxId)).thenReturn(Optional.of(inbox));
        when(inboxRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        UUID workspaceId = UuidV7.generate();
        PaymentEntity payment = pendingTopup(workspaceId);
        payment.setProviderPaymentId("yoo-unsaved-1");
        stubPayment(payment, balanceWorkspace(workspaceId));
        when(yooKassaClient.getPayment("yoo-unsaved-1")).thenReturn(response("yoo-unsaved-1", method));

        assertThatCode(() -> webhookProcessor.processInbox(inboxId)).doesNotThrowAnyException();

        assertThat(inbox.getStatus()).isEqualTo("processed");
        assertThat(inbox.getErrorMessage()).isNull();
        assertThat(payment.getStatus()).isEqualTo("succeeded");
        verify(autopaySettingsRepository, never()).save(any());
    }

    @Test
    void legacySubscriptionWithoutSavedMethodDoesNotStorePaymentMethod() {
        UUID workspaceId = UuidV7.generate();
        UUID planId = UuidV7.generate();
        PaymentEntity payment = pendingTopup(workspaceId);
        payment.setPurpose("subscription");
        payment.setPlanId(planId);
        payment.setBillingPeriod("month");
        WorkspaceEntity workspace = balanceWorkspace(workspaceId);
        workspace.setBillingModel("subscription");
        stubPayment(payment, workspace);

        PlanEntity plan = new PlanEntity();
        plan.setId(planId);
        plan.setCode("pro");
        plan.setName("Pro");
        when(planRepository.findById(planId)).thenReturn(Optional.of(plan));
        when(subscriptionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        paymentProcessor.onPaymentSucceeded(
                response(payment.getProviderPaymentId(), new PaymentMethod("bank_card", "pm-once", false)));

        ArgumentCaptor<SubscriptionEntity> saved = ArgumentCaptor.forClass(SubscriptionEntity.class);
        verify(subscriptionRepository).save(saved.capture());
        assertThat(saved.getValue().getProviderPaymentMethodId()).isNull();
        assertThat(saved.getValue().getStatus()).isEqualTo("active");
        verify(autopaySettingsRepository, never()).save(any());
    }

    @Test
    void savedPaymentMethodIsStoredAndAutopayStaysOff() {
        UUID workspaceId = UuidV7.generate();
        PaymentEntity payment = pendingTopup(workspaceId);
        stubPayment(payment, balanceWorkspace(workspaceId));
        when(autopaySettingsRepository.findById(workspaceId)).thenReturn(Optional.empty());
        when(autopaySettingsRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        paymentProcessor.onPaymentSucceeded(
                response(payment.getProviderPaymentId(), new PaymentMethod("bank_card", "pm-saved", true)));

        ArgumentCaptor<AutopaySettingsEntity> saved = ArgumentCaptor.forClass(AutopaySettingsEntity.class);
        verify(autopaySettingsRepository).save(saved.capture());
        assertThat(saved.getValue().getProviderPaymentMethodId()).isEqualTo("pm-saved");
        assertThat(saved.getValue().isEnabled()).isFalse();
        assertThat(payment.getMetadata()).containsEntry("payment_method_id", "pm-saved");
    }

    private void stubPayment(PaymentEntity payment, WorkspaceEntity workspace) {
        when(paymentRepository.findByProviderPaymentId(payment.getProviderPaymentId()))
                .thenReturn(Optional.of(payment));
        when(paymentRepository.findById(payment.getId())).thenReturn(Optional.of(payment));
        when(workspaceRepository.findByIdForUpdate(workspace.getId())).thenReturn(Optional.of(workspace));
    }

    private static PaymentEntity pendingTopup(UUID workspaceId) {
        PaymentEntity payment = new PaymentEntity();
        payment.setId(UuidV7.generate());
        payment.setWorkspaceId(workspaceId);
        payment.setProvider("yookassa");
        payment.setProviderPaymentId("yoo-" + payment.getId());
        payment.setAmount(new BigDecimal("500.00"));
        payment.setAmountKopecks(50_000L);
        payment.setCurrency("RUB");
        payment.setStatus("pending");
        payment.setPurpose("topup");
        return payment;
    }

    private static WorkspaceEntity balanceWorkspace(UUID workspaceId) {
        WorkspaceEntity workspace = new WorkspaceEntity();
        workspace.setId(workspaceId);
        workspace.setBillingModel("balance");
        workspace.setBillingStatus("active");
        return workspace;
    }

    private static PaymentResponse response(String id, PaymentMethod method) {
        return new PaymentResponse(id, "succeeded", true, new Amount("500.00", "RUB"), null, method, null, null);
    }
}
