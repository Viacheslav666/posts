package ru.posts.yookassa;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentResponse(
        @JsonProperty("id") String id,
        @JsonProperty("status") String status,
        @JsonProperty("paid") Boolean paid,
        @JsonProperty("amount") Amount amount,
        @JsonProperty("confirmation") Confirmation confirmation,
        @JsonProperty("payment_method") PaymentMethod paymentMethod,
        @JsonProperty("metadata") Map<String, String> metadata,
        @JsonProperty("cancellation_details") CancellationDetails cancellationDetails,
        @JsonProperty("recipient") Recipient recipient) {

    public PaymentResponse(
            String id,
            String status,
            Boolean paid,
            Amount amount,
            Confirmation confirmation,
            PaymentMethod paymentMethod,
            Map<String, String> metadata,
            CancellationDetails cancellationDetails) {
        this(id, status, paid, amount, confirmation, paymentMethod, metadata, cancellationDetails, null);
    }
}
