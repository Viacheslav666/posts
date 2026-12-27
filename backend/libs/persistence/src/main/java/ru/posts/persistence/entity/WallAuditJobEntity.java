package ru.posts.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "wall_audit_jobs")
public class WallAuditJobEntity extends BaseUuidEntity {

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(nullable = false)
    private String status = "queued";

    @Column(nullable = false)
    private String scope = "all";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "channel_ids", nullable = false, columnDefinition = "jsonb")
    private List<String> channelIds = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "trigger_words", nullable = false, columnDefinition = "jsonb")
    private List<String> triggerWords = new ArrayList<>();

    @Column(name = "search_ads", nullable = false)
    private boolean searchAds;

    @Column(name = "daily_limit", nullable = false)
    private int dailyLimit = 100;

    @Column(name = "communities_total", nullable = false)
    private int communitiesTotal;

    @Column(name = "communities_checked", nullable = false)
    private int communitiesChecked;

    @Column(name = "communities_checked_today", nullable = false)
    private int communitiesCheckedToday;

    @Column(name = "findings_count", nullable = false)
    private int findingsCount;

    @Column(name = "cursor_channel_index", nullable = false)
    private int cursorChannelIndex;

    @Column(name = "cursor_wall_offset", nullable = false)
    private int cursorWallOffset;

    @Column(name = "posted_from")
    private LocalDate postedFrom;

    @Column(name = "posted_to")
    private LocalDate postedTo;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "checked_channel_ids", nullable = false, columnDefinition = "jsonb")
    private List<String> checkedChannelIds = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "excluded_channel_ids", nullable = false, columnDefinition = "jsonb")
    private List<String> excludedChannelIds = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "run_channel_ids", nullable = false, columnDefinition = "jsonb")
    private List<String> runChannelIds = new ArrayList<>();

    @Column(name = "daily_counter_date")
    private LocalDate dailyCounterDate;

    @Column(name = "cancel_requested", nullable = false)
    private boolean cancelRequested;

    @Column(name = "pause_requested", nullable = false)
    private boolean pauseRequested;

    @Column(name = "delete_requested", nullable = false)
    private boolean deleteRequested;

    @Column(name = "delete_skip_ads", nullable = false)
    private boolean deleteSkipAds;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "delete_finding_ids", nullable = false, columnDefinition = "jsonb")
    private List<String> deleteFindingIds = new ArrayList<>();

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(UUID workspaceId) {
        this.workspaceId = workspaceId;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(UUID createdBy) {
        this.createdBy = createdBy;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    public List<String> getChannelIds() {
        return channelIds;
    }

    public void setChannelIds(List<String> channelIds) {
        this.channelIds = channelIds == null ? new ArrayList<>() : new ArrayList<>(channelIds);
    }

    public List<String> getTriggerWords() {
        return triggerWords;
    }

    public void setTriggerWords(List<String> triggerWords) {
        this.triggerWords = triggerWords == null ? new ArrayList<>() : new ArrayList<>(triggerWords);
    }

    public boolean isSearchAds() {
        return searchAds;
    }

    public void setSearchAds(boolean searchAds) {
        this.searchAds = searchAds;
    }

    public int getDailyLimit() {
        return dailyLimit;
    }

    public void setDailyLimit(int dailyLimit) {
        this.dailyLimit = dailyLimit;
    }

    public int getCommunitiesTotal() {
        return communitiesTotal;
    }

    public void setCommunitiesTotal(int communitiesTotal) {
        this.communitiesTotal = communitiesTotal;
    }

    public int getCommunitiesChecked() {
        return communitiesChecked;
    }

    public void setCommunitiesChecked(int communitiesChecked) {
        this.communitiesChecked = communitiesChecked;
    }

    public int getCommunitiesCheckedToday() {
        return communitiesCheckedToday;
    }

    public void setCommunitiesCheckedToday(int communitiesCheckedToday) {
        this.communitiesCheckedToday = communitiesCheckedToday;
    }

    public int getFindingsCount() {
        return findingsCount;
    }

    public void setFindingsCount(int findingsCount) {
        this.findingsCount = findingsCount;
    }

    public int getCursorChannelIndex() {
        return cursorChannelIndex;
    }

    public void setCursorChannelIndex(int cursorChannelIndex) {
        this.cursorChannelIndex = cursorChannelIndex;
    }

    public int getCursorWallOffset() {
        return cursorWallOffset;
    }

    public void setCursorWallOffset(int cursorWallOffset) {
        this.cursorWallOffset = cursorWallOffset;
    }

    public LocalDate getPostedFrom() {
        return postedFrom;
    }

    public void setPostedFrom(LocalDate postedFrom) {
        this.postedFrom = postedFrom;
    }

    public LocalDate getPostedTo() {
        return postedTo;
    }

    public void setPostedTo(LocalDate postedTo) {
        this.postedTo = postedTo;
    }

    public List<String> getCheckedChannelIds() {
        return checkedChannelIds;
    }

    public void setCheckedChannelIds(List<String> checkedChannelIds) {
        this.checkedChannelIds = checkedChannelIds == null ? new ArrayList<>() : new ArrayList<>(checkedChannelIds);
    }

    public List<String> getExcludedChannelIds() {
        return excludedChannelIds;
    }

    public void setExcludedChannelIds(List<String> excludedChannelIds) {
        this.excludedChannelIds = excludedChannelIds == null ? new ArrayList<>() : new ArrayList<>(excludedChannelIds);
    }

    public List<String> getRunChannelIds() {
        return runChannelIds;
    }

    public void setRunChannelIds(List<String> runChannelIds) {
        this.runChannelIds = runChannelIds == null ? new ArrayList<>() : new ArrayList<>(runChannelIds);
    }

    public List<String> scanChannelIds() {
        return runChannelIds == null || runChannelIds.isEmpty() ? channelIds : runChannelIds;
    }

    public LocalDate getDailyCounterDate() {
        return dailyCounterDate;
    }

    public void setDailyCounterDate(LocalDate dailyCounterDate) {
        this.dailyCounterDate = dailyCounterDate;
    }

    public boolean isCancelRequested() {
        return cancelRequested;
    }

    public void setCancelRequested(boolean cancelRequested) {
        this.cancelRequested = cancelRequested;
    }

    public boolean isPauseRequested() {
        return pauseRequested;
    }

    public void setPauseRequested(boolean pauseRequested) {
        this.pauseRequested = pauseRequested;
    }

    public boolean isDeleteRequested() {
        return deleteRequested;
    }

    public void setDeleteRequested(boolean deleteRequested) {
        this.deleteRequested = deleteRequested;
    }

    public boolean isDeleteSkipAds() {
        return deleteSkipAds;
    }

    public void setDeleteSkipAds(boolean deleteSkipAds) {
        this.deleteSkipAds = deleteSkipAds;
    }

    public List<String> getDeleteFindingIds() {
        return deleteFindingIds;
    }

    public void setDeleteFindingIds(List<String> deleteFindingIds) {
        this.deleteFindingIds = deleteFindingIds == null ? new ArrayList<>() : new ArrayList<>(deleteFindingIds);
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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
