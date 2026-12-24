package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vk_community_message_connections")
public class VkCommunityMessageConnectionEntity extends BaseUuidEntity {

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "vk_group_id", nullable = false)
    private long vkGroupId;

    @Column(nullable = false)
    private String title;

    @Column(name = "screen_name")
    private String screenName;

    @Column(name = "avatar_url")
    private String avatarUrl;

    @Column(name = "token_enc", nullable = false)
    private byte[] tokenEnc;

    @Column(nullable = false)
    private String status = "active";

    @Column(name = "connected_by")
    private UUID connectedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    public long getVkGroupId() {
        return vkGroupId;
    }

    public void setVkGroupId(long vkGroupId) {
        this.vkGroupId = vkGroupId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getScreenName() {
        return screenName;
    }

    public void setScreenName(String screenName) {
        this.screenName = screenName;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public byte[] getTokenEnc() {
        return tokenEnc;
    }

    public void setTokenEnc(byte[] tokenEnc) {
        this.tokenEnc = tokenEnc;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public UUID getConnectedBy() {
        return connectedBy;
    }

    public void setConnectedBy(UUID connectedBy) {
        this.connectedBy = connectedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
