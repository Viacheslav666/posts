package ru.posts.api.tools;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "posts.tools.vk")
public class VkToolsProperties {

    private long minIntervalMs = 450;
    private long jitterMs = 150;
    private int maxScanItems = 5000;
    private int wallDeleteMax = VkToolsLimits.WALL_DELETE_MAX;
    private int photosDeleteMax = VkToolsLimits.PHOTOS_DELETE_MAX;
    private int videosDeleteMax = VkToolsLimits.VIDEOS_DELETE_MAX;
    private int membersCleanupMax = VkToolsLimits.MEMBERS_CLEANUP_MAX;
    private int pageSize = 100;
    private boolean workerEnabled = true;
    private int maxBackoffAttempts = 5;
    private int wallAuditWorkerThreads = 12;

    public long getMinIntervalMs() {
        return minIntervalMs;
    }

    public void setMinIntervalMs(long minIntervalMs) {
        this.minIntervalMs = minIntervalMs;
    }

    public long getJitterMs() {
        return jitterMs;
    }

    public void setJitterMs(long jitterMs) {
        this.jitterMs = jitterMs;
    }

    public int getMaxScanItems() {
        return maxScanItems;
    }

    public void setMaxScanItems(int maxScanItems) {
        this.maxScanItems = maxScanItems;
    }

    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    public boolean isWorkerEnabled() {
        return workerEnabled;
    }

    public void setWorkerEnabled(boolean workerEnabled) {
        this.workerEnabled = workerEnabled;
    }

    public int getMaxBackoffAttempts() {
        return maxBackoffAttempts;
    }

    public void setMaxBackoffAttempts(int maxBackoffAttempts) {
        this.maxBackoffAttempts = maxBackoffAttempts;
    }

    public int getWallAuditWorkerThreads() {
        return wallAuditWorkerThreads;
    }

    public void setWallAuditWorkerThreads(int wallAuditWorkerThreads) {
        this.wallAuditWorkerThreads = wallAuditWorkerThreads;
    }

    public int getWallDeleteMax() {
        return wallDeleteMax;
    }

    public void setWallDeleteMax(int wallDeleteMax) {
        this.wallDeleteMax = wallDeleteMax;
    }

    public int getPhotosDeleteMax() {
        return photosDeleteMax;
    }

    public void setPhotosDeleteMax(int photosDeleteMax) {
        this.photosDeleteMax = photosDeleteMax;
    }

    public int getVideosDeleteMax() {
        return videosDeleteMax;
    }

    public void setVideosDeleteMax(int videosDeleteMax) {
        this.videosDeleteMax = videosDeleteMax;
    }

    public int getMembersCleanupMax() {
        return membersCleanupMax;
    }

    public void setMembersCleanupMax(int membersCleanupMax) {
        this.membersCleanupMax = membersCleanupMax;
    }
}
