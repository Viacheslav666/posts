package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import ru.posts.common.uuid.UuidV7;

@Entity
@Table(name = "publications")
@IdClass(PublicationId.class)
public class PublicationEntity {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Id
    @Column(name = "run_at", nullable = false, updatable = false)
    private Instant runAt;

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "post_id", nullable = false)
    private UUID postId;

    @Column(name = "variant_id", nullable = false)
    private UUID variantId;

    @Column(name = "channel_id", nullable = false)
    private UUID channelId;

    @Column(nullable = false)
    private String network;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(nullable = false)
    private String state = "pending";

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "locked_by")
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "remote_post_id")
    private String remotePostId;

    @Column(name = "remote_url")
    private String remoteUrl;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "safe_queue_slot_at")
    private Instant safeQueueSlotAt;

    @Column(name = "safe_queue_version", nullable = false)
    private long safeQueueVersion;

    @Column(name = "safe_queue_shift_reason")
    private String safeQueueShiftReason;

    @Column(name = "safe_queue_expired_hidden_at")
    private Instant safeQueueExpiredHiddenAt;

    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> meta = Map.of();

    @PrePersist
    void ensureId() {
        if (id == null) {
            id = UuidV7.generate();
        }
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public Instant getRunAt() {
        return runAt;
    }

    public void setRunAt(Instant runAt) {
        this.runAt = runAt;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    public UUID getPostId() {
        return postId;
    }

    public void setPostId(UUID postId) {
        this.postId = postId;
    }

    public UUID getVariantId() {
        return variantId;
    }

    public void setVariantId(UUID variantId) {
        this.variantId = variantId;
    }

    public UUID getChannelId() {
        return channelId;
    }

    public void setChannelId(UUID channelId) {
        this.channelId = channelId;
    }

    public String getNetwork() {
        return network;
    }

    public void setNetwork(String network) {
        this.network = network;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public int getAttempts() {
        return attempts;
    }

    public void setAttempts(int attempts) {
        this.attempts = attempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public void setNextAttemptAt(Instant nextAttemptAt) {
        this.nextAttemptAt = nextAttemptAt;
    }

    public String getLockedBy() {
        return lockedBy;
    }

    public void setLockedBy(String lockedBy) {
        this.lockedBy = lockedBy;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public void setLockedUntil(Instant lockedUntil) {
        this.lockedUntil = lockedUntil;
    }

    public String getRemotePostId() {
        return remotePostId;
    }

    public void setRemotePostId(String remotePostId) {
        this.remotePostId = remotePostId;
    }

    public String getRemoteUrl() {
        return remoteUrl;
    }

    public void setRemoteUrl(String remoteUrl) {
        this.remoteUrl = remoteUrl;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Map<String, Object> getMeta() {
        return meta;
    }

    public void setMeta(Map<String, Object> meta) {
        this.meta = meta == null ? Map.of() : meta;
    }

    public Instant getSafeQueueSlotAt() {
        return safeQueueSlotAt;
    }

    public void setSafeQueueSlotAt(Instant safeQueueSlotAt) {
        this.safeQueueSlotAt = safeQueueSlotAt;
    }

    public long getSafeQueueVersion() {
        return safeQueueVersion;
    }

    public void setSafeQueueVersion(long safeQueueVersion) {
        this.safeQueueVersion = safeQueueVersion;
    }

    public String getSafeQueueShiftReason() {
        return safeQueueShiftReason;
    }

    public void setSafeQueueShiftReason(String safeQueueShiftReason) {
        this.safeQueueShiftReason = safeQueueShiftReason;
    }

    public Instant getSafeQueueExpiredHiddenAt() {
        return safeQueueExpiredHiddenAt;
    }

    public void setSafeQueueExpiredHiddenAt(Instant safeQueueExpiredHiddenAt) {
        this.safeQueueExpiredHiddenAt = safeQueueExpiredHiddenAt;
    }
}
