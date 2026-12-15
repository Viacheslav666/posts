package ru.posts.ingest;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import ru.posts.grabber.fetch.SourceCandidate;
import ru.posts.grabber.log.GrabberLogRedactor;
import ru.posts.grabber.read.GrabberReadException;
import ru.posts.grabber.read.GrabberReadService;
import ru.posts.messaging.ingest.GrabberReadCommand;
import ru.posts.messaging.ingest.GrabberReadReply;
import ru.posts.messaging.topology.IngestTopology;

/** VK preview and screen-name resolution. Does not scan, publish, or move a checkpoint. */
@Component
public class GrabberReadListener {

    private static final Logger log = LoggerFactory.getLogger(GrabberReadListener.class);

    private final GrabberReadService reads;

    public GrabberReadListener(GrabberReadService reads) {
        this.reads = reads;
    }

    @RabbitListener(queues = IngestTopology.GRABBER_READ_QUEUE)
    public GrabberReadReply onMessage(GrabberReadCommand command) {
        try {
            if (command == null) {
                return fail("validation_failed", "Пустой запрос чтения VK");
            }
            if ("resolve".equals(command.operation())) {
                List<String> ids = reads.resolve(command.workspaceId(), command.channelId(), command.sourceIds());
                return new GrabberReadReply(true, null, null, ids, List.of());
            }
            int limit = command.limit() == null ? 5 : command.limit();
            List<GrabberReadReply.Item> items =
                    reads.preview(command.workspaceId(), command.channelId(), command.sourceIds(), limit).stream()
                            .map(GrabberReadListener::item)
                            .toList();
            return new GrabberReadReply(true, null, null, List.of(), items);
        } catch (GrabberReadException ex) {
            return fail(ex.code(), GrabberLogRedactor.redact(ex.getMessage()));
        } catch (RuntimeException ex) {
            log.warn("Grabber read failed: {}", GrabberLogRedactor.redact(ex.getMessage()));
            return fail("ingest_source_unreachable", "Не удалось прочитать источник VK");
        }
    }

    private static GrabberReadReply fail(String code, String message) {
        return new GrabberReadReply(false, code, message, List.of(), List.of());
    }

    private static GrabberReadReply.Item item(SourceCandidate candidate) {
        return new GrabberReadReply.Item(
                candidate.sourceNetwork(),
                candidate.sourceId(),
                candidate.remotePostId(),
                candidate.sourcePermalink(),
                candidate.sourceName(),
                candidate.contentText());
    }
}
