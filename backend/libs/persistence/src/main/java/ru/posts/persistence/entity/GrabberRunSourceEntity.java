package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "grabber_run_sources")
public class GrabberRunSourceEntity extends BaseUuidEntity {

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(name = "rule_id", nullable = false)
    private UUID ruleId;

    @Column(name = "source_key", nullable = false)
    private String sourceKey;

    @Column(name = "owner_id")
    private String ownerId;

    @Column(nullable = false)
    private String status;

    @Column
    private String reason;

    @Column(name = "vk_error_code")
    private Integer vkErrorCode;

    @Column(name = "vk_error_msg")
    private String vkErrorMsg;

    @Column(name = "items_found", nullable = false)
    private int itemsFound;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public UUID getRunId() {
        return runId;
    }

    public void setRunId(UUID runId) {
        this.runId = runId;
    }

    public UUID getRuleId() {
        return ruleId;
    }

    public void setRuleId(UUID ruleId) {
        this.ruleId = ruleId;
    }

    public String getSourceKey() {
        return sourceKey;
    }

    public void setSourceKey(String sourceKey) {
        this.sourceKey = sourceKey;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public Integer getVkErrorCode() {
        return vkErrorCode;
    }

    public void setVkErrorCode(Integer vkErrorCode) {
        this.vkErrorCode = vkErrorCode;
    }

    public String getVkErrorMsg() {
        return vkErrorMsg;
    }

    public void setVkErrorMsg(String vkErrorMsg) {
        this.vkErrorMsg = vkErrorMsg;
    }

    public int getItemsFound() {
        return itemsFound;
    }

    public void setItemsFound(int itemsFound) {
        this.itemsFound = itemsFound;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
