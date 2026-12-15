package ru.posts.api.ingest;

import java.util.List;
import java.util.UUID;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.posts.grabber.fetch.SourceCandidate;
import ru.posts.grabber.read.GrabberReadException;
import ru.posts.grabber.read.GrabberReadGateway;
import ru.posts.messaging.ingest.GrabberReadCommand;
import ru.posts.messaging.ingest.GrabberReadReply;
import ru.posts.messaging.topology.IngestTopology;

/** Asks the ingest worker to read VK. This process does not call VK. */
@Component
@ConditionalOnBean(RabbitTemplate.class)
@ConditionalOnProperty(prefix = "posts.grabber.read", name = "transport", havingValue = "rabbit", matchIfMissing = true)
public class RabbitGrabberReadGateway implements GrabberReadGateway {

    private final RabbitTemplate rabbitTemplate;

    public RabbitGrabberReadGateway(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @Override
    public List<SourceCandidate> preview(UUID workspaceId, UUID channelId, List<String> sourceIds, int limit) {
        GrabberReadReply reply = ask(new GrabberReadCommand("preview", workspaceId, channelId, sourceIds, limit));
        if (reply.items() == null) {
            return List.of();
        }
        return reply.items().stream()
                .map(item -> SourceCandidate.of(
                        item.sourceNetwork(),
                        item.sourceId(),
                        item.remotePostId(),
                        item.sourcePermalink(),
                        item.sourceName(),
                        item.contentText(),
                        null,
                        List.of(),
                        List.of(),
                        List.of(),
                        false,
                        false,
                        java.util.Map.of()))
                .toList();
    }

    @Override
    public List<String> resolve(UUID workspaceId, UUID channelId, List<String> sourceIds) {
        GrabberReadReply reply = ask(new GrabberReadCommand("resolve", workspaceId, channelId, sourceIds, null));
        return reply.resolvedIds() == null ? List.of() : reply.resolvedIds();
    }

    private GrabberReadReply ask(GrabberReadCommand command) {
        Object raw;
        try {
            raw = rabbitTemplate.convertSendAndReceive(
                    IngestTopology.INGEST_EXCHANGE, IngestTopology.GRABBER_READ_ROUTING_KEY, command);
        } catch (AmqpException ex) {
            throw new GrabberReadException("grabber_read_unavailable", "Сервис чтения VK недоступен");
        }
        if (!(raw instanceof GrabberReadReply reply)) {
            throw new GrabberReadException("grabber_read_unavailable", "Сервис чтения VK недоступен");
        }
        if (!reply.ok()) {
            throw new GrabberReadException(
                    reply.errorCode() == null ? "ingest_source_unreachable" : reply.errorCode(),
                    reply.errorMessage() == null ? "Не удалось прочитать источник VK" : reply.errorMessage());
        }
        return reply;
    }
}
