package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "vk_contests")
public class VkContestEntity extends BaseUuidEntity {

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "channel_id", nullable = false)
    private UUID channelId;

    @Column(name = "contest_type", nullable = false)
    private String contestType;

    @Column(name = "theme_preset")
    private String themePreset;

    @Column(nullable = false)
    private String title;

    @Column(name = "post_id")
    private String postId;

    @Column(nullable = false)
    private boolean enabled = true;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config_json", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> configJson = new LinkedHashMap<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "prizes_json", nullable = false, columnDefinition = "jsonb")
    private List<Map<String, Object>> prizesJson = new ArrayList<>();

    @Column(name = "max_attempts_per_user", nullable = false)
    private int maxAttemptsPerUser = 1;

    @Column(name = "require_subscription", nullable = false)
    private boolean requireSubscription;

    @Column(name = "require_repost", nullable = false)
    private boolean requireRepost;

    @Column(name = "starts_at")
    private Instant startsAt;

    @Column(name = "ends_at")
    private Instant endsAt;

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

    public UUID getChannelId() {
        return channelId;
    }

    public void setChannelId(UUID channelId) {
        this.channelId = channelId;
    }

    public String getContestType() {
        return contestType;
    }

    public void setContestType(String contestType) {
        this.contestType = contestType;
    }

    public String getThemePreset() {
        return themePreset;
    }

    public void setThemePreset(String themePreset) {
        this.themePreset = themePreset;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getPostId() {
        return postId;
    }

    public void setPostId(String postId) {
        this.postId = postId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, Object> getConfigJson() {
        return configJson;
    }

    public void setConfigJson(Map<String, Object> configJson) {
        this.configJson = configJson == null ? new LinkedHashMap<>() : configJson;
    }

    public List<Map<String, Object>> getPrizesJson() {
        return prizesJson;
    }

    public void setPrizesJson(List<Map<String, Object>> prizesJson) {
        this.prizesJson = prizesJson == null ? new ArrayList<>() : prizesJson;
    }

    public int getMaxAttemptsPerUser() {
        return maxAttemptsPerUser;
    }

    public void setMaxAttemptsPerUser(int maxAttemptsPerUser) {
        this.maxAttemptsPerUser = maxAttemptsPerUser;
    }

    public boolean isRequireSubscription() {
        return requireSubscription;
    }

    public void setRequireSubscription(boolean requireSubscription) {
        this.requireSubscription = requireSubscription;
    }

    public boolean isRequireRepost() {
        return requireRepost;
    }

    public void setRequireRepost(boolean requireRepost) {
        this.requireRepost = requireRepost;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    public void setStartsAt(Instant startsAt) {
        this.startsAt = startsAt;
    }

    public Instant getEndsAt() {
        return endsAt;
    }

    public void setEndsAt(Instant endsAt) {
        this.endsAt = endsAt;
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
