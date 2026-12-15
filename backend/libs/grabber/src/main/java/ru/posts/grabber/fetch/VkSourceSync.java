package ru.posts.grabber.fetch;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pages a VK wall with overlap and a per-owner checkpoint so posts that arrive between scans are
 * not dropped when they no longer fit in one page.
 */
public final class VkSourceSync {

    private VkSourceSync() {}

    public record Checkpoint(
            Long headPostId, Instant headPostDate, Long syncedThroughPostId, Long coveredFromPostId, boolean anchored) {

        public static Checkpoint none() {
            return new Checkpoint(null, null, null, null, false);
        }
    }

    public record Settings(int pageSize, int maxPages, int maxPosts, int overlap) {

        public Settings {
            pageSize = Math.max(1, Math.min(pageSize, 100));
            maxPages = Math.max(1, maxPages);
            maxPosts = Math.max(1, maxPosts);
            overlap = Math.max(0, overlap);
        }
    }

    public record SeenPost(long id, Instant date, boolean pinned, SourceCandidate candidate) {}

    @FunctionalInterface
    public interface PageSource {
        List<SeenPost> load(int offset, int count);
    }

    public record Result(List<SourceCandidate> posts, Checkpoint checkpoint, boolean lagging, boolean anchorOnly) {}

    public static Result scan(Checkpoint previous, boolean importHistory, Settings settings, PageSource pages) {
        Checkpoint cp = previous == null ? Checkpoint.none() : previous;
        boolean first = !cp.anchored();
        if (first && !importHistory) {
            List<SeenPost> page = pages.load(0, settings.pageSize());
            if (page.isEmpty()) {
                return new Result(List.of(), new Checkpoint(null, null, null, null, true), false, true);
            }
            SeenPost newest = newest(page);
            return new Result(
                    List.of(), new Checkpoint(newest.id(), newest.date(), newest.id(), null, true), false, true);
        }

        Long stopAt = stopAt(cp, importHistory && first);
        List<SeenPost> imported = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        int offset = 0;
        int walked = 0;
        int productive = 0;
        int safety = settings.maxPages() * 5;
        int overlapLeft = settings.overlap();
        boolean reached = false;
        while (productive < settings.maxPages() && walked < safety && imported.size() < settings.maxPosts()) {
            List<SeenPost> page = pages.load(offset, settings.pageSize());
            walked++;
            if (page.isEmpty()) {
                reached = true;
                break;
            }
            boolean repeat = true;
            boolean useful = false;
            for (SeenPost post : page) {
                if (!seen.add(post.id())) {
                    continue;
                }
                repeat = false;
                if (stopAt != null && post.id() <= stopAt && !post.pinned()) {
                    overlapLeft--;
                    if (overlapLeft <= 0) {
                        reached = true;
                        break;
                    }
                    continue;
                }
                if (alreadyCovered(cp, post.id())) {
                    continue;
                }
                useful = true;
                imported.add(post);
                if (imported.size() >= settings.maxPosts()) {
                    break;
                }
            }
            if (repeat) {
                reached = true;
                break;
            }
            if (useful) {
                productive++;
            }
            if (reached || imported.size() >= settings.maxPosts()) {
                break;
            }
            if (page.size() < settings.pageSize()) {
                reached = true;
                break;
            }
            offset += settings.pageSize();
        }
        boolean lagging = !reached;
        return new Result(candidates(imported), advance(cp, imported, reached), lagging, false);
    }

    private static Long stopAt(Checkpoint cp, boolean fullHistory) {
        if (fullHistory || !cp.anchored()) {
            return null;
        }
        if (cp.coveredFromPostId() != null) {
            return cp.syncedThroughPostId();
        }
        return cp.headPostId();
    }

    private static boolean alreadyCovered(Checkpoint cp, long id) {
        if (!cp.anchored() || cp.headPostId() == null) {
            return false;
        }
        if (id > cp.headPostId()) {
            return false;
        }
        if (cp.coveredFromPostId() == null) {
            return true;
        }
        return id >= cp.coveredFromPostId();
    }

    private static Checkpoint advance(Checkpoint cp, List<SeenPost> imported, boolean reached) {
        if (imported.isEmpty()) {
            Long head = cp.headPostId();
            return new Checkpoint(head, cp.headPostDate(), head, null, true);
        }
        SeenPost top = newest(imported);
        SeenPost bottom = oldest(imported);
        long newHead = cp.headPostId() == null ? top.id() : Math.max(cp.headPostId(), top.id());
        Instant headDate = top.date() != null ? top.date() : cp.headPostDate();
        if (reached) {
            return new Checkpoint(newHead, headDate, newHead, null, true);
        }
        Long synced = cp.syncedThroughPostId();
        if (cp.coveredFromPostId() != null && bottom.id() < cp.coveredFromPostId()) {
            return new Checkpoint(newHead, headDate, synced, bottom.id(), true);
        }
        if (cp.coveredFromPostId() != null) {
            return new Checkpoint(newHead, headDate, synced, cp.coveredFromPostId(), true);
        }
        return new Checkpoint(newHead, headDate, cp.headPostId(), bottom.id(), true);
    }

    private static List<SourceCandidate> candidates(List<SeenPost> posts) {
        List<SourceCandidate> out = new ArrayList<>(posts.size());
        for (SeenPost post : posts) {
            out.add(post.candidate());
        }
        return List.copyOf(out);
    }

    private static SeenPost newest(List<SeenPost> posts) {
        SeenPost best = posts.getFirst();
        for (SeenPost post : posts) {
            if (post.id() > best.id()) {
                best = post;
            }
        }
        return best;
    }

    private static SeenPost oldest(List<SeenPost> posts) {
        SeenPost best = posts.getFirst();
        for (SeenPost post : posts) {
            if (post.id() < best.id()) {
                best = post;
            }
        }
        return best;
    }

    public static long postId(SourceCandidate candidate) {
        String remote = candidate.remotePostId() == null ? "" : candidate.remotePostId();
        int split = remote.lastIndexOf('_');
        if (split < 0 || split == remote.length() - 1) {
            return 0L;
        }
        try {
            return Long.parseLong(remote.substring(split + 1));
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    public static boolean pinned(SourceCandidate candidate) {
        if (candidate.rawPayload() == null || candidate.rawPayload().get("is_pinned") == null) {
            return false;
        }
        Object value = candidate.rawPayload().get("is_pinned");
        if (value instanceof Boolean flag) {
            return flag;
        }
        return "1".equals(value.toString()) || "true".equalsIgnoreCase(value.toString());
    }
}
