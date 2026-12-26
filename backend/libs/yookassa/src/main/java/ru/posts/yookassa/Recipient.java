package ru.posts.yookassa;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Recipient(@JsonProperty("account_id") String accountId, @JsonProperty("gateway_id") String gatewayId) {}
