package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "grabber_source_checkpoints")
public class GrabberSourceCheckpointEntity extends BaseUuidEntity {

    @Column(name = "rule_id", nullable = false)
    private UUID ruleId;

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "owner_id", nullable = false)
    private String ownerId;

    @Column(name = "head_post_id")
    private Long headPostId;

    @Column(name = "head_post_date")
    private Instant headPostDate;

    @Column(name = "synced_through_post_id")
    private Long syncedThroughPostId;

    @Column(name = "covered_from_post_id")
    private Long coveredFromPostId;

    @Column(nullable = false)
    private boolean anchored;

    @Column(nullable = false)
    private boolean lagging;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public UUID getRuleId() {
        return ruleId;
    }

    public void setRuleId(UUID ruleId) {
        this.ruleId = ruleId;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public Long getHeadPostId() {
        return headPostId;
    }

    public void setHeadPostId(Long headPostId) {
        this.headPostId = headPostId;
    }

    public Instant getHeadPostDate() {
        return headPostDate;
    }

    public void setHeadPostDate(Instant headPostDate) {
        this.headPostDate = headPostDate;
    }

    public Long getSyncedThroughPostId() {
        return syncedThroughPostId;
    }

    public void setSyncedThroughPostId(Long syncedThroughPostId) {
        this.syncedThroughPostId = syncedThroughPostId;
    }

    public Long getCoveredFromPostId() {
        return coveredFromPostId;
    }

    public void setCoveredFromPostId(Long coveredFromPostId) {
        this.coveredFromPostId = coveredFromPostId;
    }

    public boolean isAnchored() {
        return anchored;
    }

    public void setAnchored(boolean anchored) {
        this.anchored = anchored;
    }

    public boolean isLagging() {
        return lagging;
    }

    public void setLagging(boolean lagging) {
        this.lagging = lagging;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
