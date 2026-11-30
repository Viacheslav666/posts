package ru.posts.scheduler.billing;

/** Whether a workspace has a YooKassa payment method id that autopay can charge. */
final class SavedPaymentMethods {

    private SavedPaymentMethods() {}

    static boolean present(String providerPaymentMethodId) {
        return providerPaymentMethodId != null && !providerPaymentMethodId.isBlank();
    }
}
