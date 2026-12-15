package ru.posts.grabber.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "posts.grabber")
public class GrabberProperties {

    /** Feature flag for type=website (BE-17b). When false, API returns 404. */
    private boolean websiteEnabled = true;

    private boolean multiTargetEnabled;

    public boolean isMultiTargetEnabled() {
        return multiTargetEnabled;
    }

    public void setMultiTargetEnabled(boolean enabled) {
        multiTargetEnabled = enabled;
    }

    private Media media = new Media();

    private Scan scan = new Scan();

    /** Rewrite provider. Disabled until {@code posts.grabber.ai.enabled=true}. No API keys live here. */
    private final Ai ai = new Ai();

    /** How long a worker may hold a scan before another worker may resume it. */
    private Duration runLease = Duration.ofMinutes(15);

    /**
     * wall.post {@code action_button} is not a documented parameter we can verify from CI. Off until
     * {@code posts.grabber.action-button.enabled=true}.
     */
    private final ActionButton actionButton = new ActionButton();

    /**
     * {@code posts.grabber.postponed-repost.enabled}. Off until {@code wall.repost} publish_date is
     * confirmed on real VK. The publish path stays in code and runs only when this is true.
     */
    private PostponedRepost postponedRepost = new PostponedRepost();

    public boolean isWebsiteEnabled() {
        return websiteEnabled;
    }

    public void setWebsiteEnabled(boolean websiteEnabled) {
        this.websiteEnabled = websiteEnabled;
    }

    public Media getMedia() {
        return media;
    }

    public void setMedia(Media media) {
        this.media = media == null ? new Media() : media;
    }

    public Scan getScan() {
        return scan;
    }

    public void setScan(Scan scan) {
        this.scan = scan == null ? new Scan() : scan;
    }

    public Ai getAi() {
        return ai;
    }

    public Duration getRunLease() {
        return runLease == null ? Duration.ofMinutes(15) : runLease;
    }

    public void setRunLease(Duration runLease) {
        this.runLease = runLease == null ? Duration.ofMinutes(15) : runLease;
    }

    public ActionButton getActionButton() {
        return actionButton;
    }

    public boolean isPostponedRepostEnabled() {
        return postponedRepost != null && postponedRepost.isEnabled();
    }

    public PostponedRepost getPostponedRepost() {
        return postponedRepost;
    }

    public void setPostponedRepost(PostponedRepost postponedRepost) {
        this.postponedRepost = postponedRepost == null ? new PostponedRepost() : postponedRepost;
    }

    /** Re-upload of grabbed photos/videos into the target VK community. */
    public static class Media {

        /**
         * Download + photos.saveWallPhoto into the target group. Off by default: VK ID user tokens
         * do not include the photos scope, so the source photo is attached by reference.
         */
        private boolean reuploadPhotos = false;

        private long maxPhotoBytes = 20L * 1024 * 1024;

        /** Product rule: only public videos up to 50 MB are re-uploaded. */
        private long maxVideoBytes = 50L * 1024 * 1024;

        public boolean isReuploadPhotos() {
            return reuploadPhotos;
        }

        public void setReuploadPhotos(boolean reuploadPhotos) {
            this.reuploadPhotos = reuploadPhotos;
        }

        public long getMaxPhotoBytes() {
            return maxPhotoBytes;
        }

        public void setMaxPhotoBytes(long maxPhotoBytes) {
            this.maxPhotoBytes = maxPhotoBytes;
        }

        public long getMaxVideoBytes() {
            return maxVideoBytes;
        }

        public void setMaxVideoBytes(long maxVideoBytes) {
            this.maxVideoBytes = maxVideoBytes;
        }
    }

    /** wall.get pagination and the first-connect history policy. */
    public static class Scan {

        private int pageSize = 20;
        private int maxPages = 5;
        private int maxPosts = 100;
        private int overlap = 5;

        /**
         * When false, the first successful read only stores the newest post id and imports nothing.
         * History import is a separate explicit action ({@code import_history} on the rule).
         */
        private boolean importHistoryOnFirstScan = false;

        public int getPageSize() {
            return pageSize;
        }

        public void setPageSize(int pageSize) {
            this.pageSize = pageSize;
        }

        public int getMaxPages() {
            return maxPages;
        }

        public void setMaxPages(int maxPages) {
            this.maxPages = maxPages;
        }

        public int getMaxPosts() {
            return maxPosts;
        }

        public void setMaxPosts(int maxPosts) {
            this.maxPosts = maxPosts;
        }

        public int getOverlap() {
            return overlap;
        }

        public void setOverlap(int overlap) {
            this.overlap = overlap;
        }

        public boolean isImportHistoryOnFirstScan() {
            return importHistoryOnFirstScan;
        }

        public void setImportHistoryOnFirstScan(boolean importHistoryOnFirstScan) {
            this.importHistoryOnFirstScan = importHistoryOnFirstScan;
        }
    }

    public static class Ai {
        private boolean enabled = false;
        private long costKopecks = 100L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getCostKopecks() {
            return costKopecks;
        }

        public void setCostKopecks(long costKopecks) {
            this.costKopecks = costKopecks;
        }
    }

    public static class ActionButton {
        private boolean enabled = false;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class PostponedRepost {
        private boolean enabled = false;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }
}
