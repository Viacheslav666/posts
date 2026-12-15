package ru.posts.grabber.read;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import ru.posts.grabber.fetch.GrabberSourceStatus;
import ru.posts.grabber.fetch.SourceCandidate;
import ru.posts.grabber.fetch.VkWallFetcher;
import ru.posts.grabber.log.GrabberLogRedactor;
import ru.posts.grabber.token.GrabberTokenProvider;

/**
 * Preview and screen-name lookup. Does not move checkpoints, create runs or spend the manual-scan
 * limit.
 */
@Service
@Profile("!openapi")
public class GrabberReadService {

    private final GrabberTokenProvider tokenProvider;
    private final VkWallFetcher vkWallFetcher;

    public GrabberReadService(GrabberTokenProvider tokenProvider, VkWallFetcher vkWallFetcher) {
        this.tokenProvider = tokenProvider;
        this.vkWallFetcher = vkWallFetcher;
    }

    public List<SourceCandidate> preview(UUID workspaceId, UUID channelId, List<String> sourceIds, int limit) {
        String token = requireToken(workspaceId, channelId);
        int capped = Math.min(20, Math.max(1, limit));
        List<SourceCandidate> all = new ArrayList<>();
        if (sourceIds == null) {
            return all;
        }
        for (String id : sourceIds) {
            all.addAll(vkWallFetcher.fetch(id, token, capped));
        }
        return all;
    }

    public List<String> resolve(UUID workspaceId, UUID channelId, List<String> sourceIds) {
        List<String> ids = sourceIds == null ? List.of() : sourceIds;
        boolean needsVk = ids.stream().anyMatch(id -> id == null || !id.matches("-?\\d+"));
        String token = needsVk ? requireToken(workspaceId, channelId) : null;
        List<String> resolved = new ArrayList<>();
        for (String id : ids) {
            String owner;
            if (id != null && id.matches("-?\\d+")) {
                owner = id.startsWith("-") ? id : "-" + id;
            } else {
                owner = vkWallFetcher.resolveCommunityOwnerId(id, token);
            }
            if (!resolved.contains(owner)) {
                resolved.add(owner);
            }
        }
        return resolved;
    }

    private String requireToken(UUID workspaceId, UUID channelId) {
        Optional<String> token = tokenProvider.resolveVkToken(workspaceId, channelId);
        if (token.isEmpty()) {
            throw new GrabberReadException("grabber_token_missing", GrabberSourceStatus.TOKEN_MISSING_REASON);
        }
        return token.get();
    }

    public static String safeMessage(RuntimeException ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return "Не удалось прочитать источник VK";
        }
        return GrabberLogRedactor.redact(message);
    }
}
