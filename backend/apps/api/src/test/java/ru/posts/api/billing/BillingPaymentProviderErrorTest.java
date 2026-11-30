package ru.posts.api.billing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import ru.posts.api.error.ProblemCodes;
import ru.posts.yookassa.YooKassaException;

class BillingPaymentProviderErrorTest {

    @Test
    void provider4xxBecomesReadableBadRequest() {
        YooKassaException ex = new YooKassaException(
                "YooKassa HTTP 403: This store can't make recurring payments", 403, new RuntimeException("stack"));

        var api = BillingServiceImpl.paymentProviderError(ex);

        assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.getCode()).isEqualTo(ProblemCodes.PAYMENT_PROVIDER_ERROR);
        assertThat(api.getMessage()).contains("This store can't make recurring payments");
        assertThat(api.getMessage()).doesNotContain("\tat ");
        assertThat(api.getMessage()).doesNotContain("RuntimeException");
    }

    @Test
    void provider5xxStaysBadGateway() {
        YooKassaException ex = new YooKassaException("YooKassa HTTP 502: upstream unavailable", 502, null);

        var api = BillingServiceImpl.paymentProviderError(ex);

        assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(api.getMessage()).contains("upstream unavailable");
    }

    @Test
    void missingStatusStaysBadGateway() {
        var api = BillingServiceImpl.paymentProviderError(new YooKassaException("YooKassa timeout: connect"));

        assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(api.getMessage()).isEqualTo("YooKassa payment failed: YooKassa timeout: connect");
    }
}
