package ru.posts.billing.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import ru.posts.billing.BillingPaymentProcessor;
import ru.posts.billing.BillingSettlementProperties;
import ru.posts.persistence.repository.PaymentRepository;

@AutoConfiguration
@ConditionalOnClass({PaymentRepository.class, BillingPaymentProcessor.class})
@EnableConfigurationProperties(BillingSettlementProperties.class)
public class BillingAutoConfiguration {}
