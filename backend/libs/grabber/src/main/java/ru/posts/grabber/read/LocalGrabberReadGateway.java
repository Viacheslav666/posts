package ru.posts.grabber.read;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.posts.grabber.fetch.SourceCandidate;

/** In-process read path used by the ingest worker and by the API test profile. */
@Component
@ConditionalOnProperty(prefix = "posts.grabber.read", name = "transport", havingValue = "local")
public class LocalGrabberReadGateway implements GrabberReadGateway {

    private final GrabberReadService service;

    public LocalGrabberReadGateway(GrabberReadService service) {
        this.service = service;
    }

    @Override
    public List<SourceCandidate> preview(UUID workspaceId, UUID channelId, List<String> sourceIds, int limit) {
        return service.preview(workspaceId, channelId, sourceIds, limit);
    }

    @Override
    public List<String> resolve(UUID workspaceId, UUID channelId, List<String> sourceIds) {
        return service.resolve(workspaceId, channelId, sourceIds);
    }
}
