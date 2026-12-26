package ru.posts.billing;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "posts.billing")
public class BillingSettlementProperties {

    private String model = "balance";

    private long autopayDefaultThresholdKopecks = 10_000L;

    private long autopayDefaultTopupKopecks = 50_000L;

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public boolean isBalanceModel() {
        return !"subscription".equalsIgnoreCase(model);
    }

    public long getAutopayDefaultThresholdKopecks() {
        return autopayDefaultThresholdKopecks;
    }

    public void setAutopayDefaultThresholdKopecks(long autopayDefaultThresholdKopecks) {
        this.autopayDefaultThresholdKopecks = autopayDefaultThresholdKopecks;
    }

    public long getAutopayDefaultTopupKopecks() {
        return autopayDefaultTopupKopecks;
    }

    public void setAutopayDefaultTopupKopecks(long autopayDefaultTopupKopecks) {
        this.autopayDefaultTopupKopecks = autopayDefaultTopupKopecks;
    }
}
