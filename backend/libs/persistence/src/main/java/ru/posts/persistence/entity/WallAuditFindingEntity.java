package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wall_audit_findings")
public class WallAuditFindingEntity extends BaseUuidEntity {

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "channel_id")
    private UUID channelId;

    @Column(name = "community_external_id", nullable = false)
    private String communityExternalId;

    @Column(name = "community_title")
    private String communityTitle;

    @Column(name = "community_url", nullable = false)
    private String communityUrl;

    @Column(name = "owner_id", nullable = false)
    private long ownerId;

    @Column(name = "post_id", nullable = false)
    private long postId;

    @Column(name = "post_url", nullable = false)
    private String postUrl;

    @Column(name = "post_text")
    private String postText;

    @Column(name = "trigger_word")
    private String triggerWord;

    @Column(name = "is_ad", nullable = false)
    private boolean ad;

    @Column(name = "erid")
    private String erid;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    @Column(nullable = false)
    private String status = "pending";

    @Column(name = "delete_error_code")
    private Integer deleteErrorCode;

    @Column(name = "delete_error_message")
    private String deleteErrorMessage;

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

    public UUID getJobId() {
        return jobId;
    }

    public void setJobId(UUID jobId) {
        this.jobId = jobId;
    }

    public UUID getChannelId() {
        return channelId;
    }

    public void setChannelId(UUID channelId) {
        this.channelId = channelId;
    }

    public String getCommunityExternalId() {
        return communityExternalId;
    }

    public void setCommunityExternalId(String communityExternalId) {
        this.communityExternalId = communityExternalId;
    }

    public String getCommunityTitle() {
        return communityTitle;
    }

    public void setCommunityTitle(String communityTitle) {
        this.communityTitle = communityTitle;
    }

    public String getCommunityUrl() {
        return communityUrl;
    }

    public void setCommunityUrl(String communityUrl) {
        this.communityUrl = communityUrl;
    }

    public long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(long ownerId) {
        this.ownerId = ownerId;
    }

    public long getPostId() {
        return postId;
    }

    public void setPostId(long postId) {
        this.postId = postId;
    }

    public String getPostUrl() {
        return postUrl;
    }

    public void setPostUrl(String postUrl) {
        this.postUrl = postUrl;
    }

    public String getPostText() {
        return postText;
    }

    public void setPostText(String postText) {
        this.postText = postText;
    }

    public String getTriggerWord() {
        return triggerWord;
    }

    public void setTriggerWord(String triggerWord) {
        this.triggerWord = triggerWord;
    }

    public boolean isAd() {
        return ad;
    }

    public void setAd(boolean ad) {
        this.ad = ad;
    }

    public String getErid() {
        return erid;
    }

    public void setErid(String erid) {
        this.erid = erid;
    }

    public Instant getPostedAt() {
        return postedAt;
    }

    public void setPostedAt(Instant postedAt) {
        this.postedAt = postedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getDeleteErrorCode() {
        return deleteErrorCode;
    }

    public void setDeleteErrorCode(Integer deleteErrorCode) {
        this.deleteErrorCode = deleteErrorCode;
    }

    public String getDeleteErrorMessage() {
        return deleteErrorMessage;
    }

    public void setDeleteErrorMessage(String deleteErrorMessage) {
        this.deleteErrorMessage = deleteErrorMessage;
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
