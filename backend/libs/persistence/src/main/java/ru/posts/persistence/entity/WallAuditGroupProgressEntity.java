package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "wall_audit_group_progress")
public class WallAuditGroupProgressEntity extends BaseUuidEntity {

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "channel_id", nullable = false)
    private UUID channelId;

    @Column(name = "checked_until")
    private LocalDate checkedUntil;

    @Column(name = "wall_complete", nullable = false)
    private boolean wallComplete;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    public UUID getChannelId() {
        return channelId;
    }

    public void setChannelId(UUID channelId) {
        this.channelId = channelId;
    }

    public LocalDate getCheckedUntil() {
        return checkedUntil;
    }

    public void setCheckedUntil(LocalDate checkedUntil) {
        this.checkedUntil = checkedUntil;
    }

    public boolean isWallComplete() {
        return wallComplete;
    }

    public void setWallComplete(boolean wallComplete) {
        this.wallComplete = wallComplete;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
