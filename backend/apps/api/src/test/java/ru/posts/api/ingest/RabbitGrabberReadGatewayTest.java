package ru.posts.api.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import ru.posts.grabber.fetch.SourceCandidate;
import ru.posts.grabber.read.GrabberReadException;
import ru.posts.messaging.ingest.GrabberReadCommand;
import ru.posts.messaging.ingest.GrabberReadReply;
import ru.posts.messaging.topology.IngestTopology;

class RabbitGrabberReadGatewayTest {

    @Test
    void previewAsksIngestAndDoesNotTalkToVkItself() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        when(rabbit.convertSendAndReceive(
                        eq(IngestTopology.INGEST_EXCHANGE),
                        eq(IngestTopology.GRABBER_READ_ROUTING_KEY),
                        any(GrabberReadCommand.class)))
                .thenReturn(new GrabberReadReply(
                        true,
                        null,
                        null,
                        List.of(),
                        List.of(new GrabberReadReply.Item(
                                "vk", "-123", "10", "https://vk.com/wall-123_10", "Group", "text"))));
        RabbitGrabberReadGateway gateway = new RabbitGrabberReadGateway(rabbit);

        List<SourceCandidate> items = gateway.preview(UUID.randomUUID(), null, List.of("-123"), 5);

        assertThat(items).hasSize(1);
        assertThat(items.getFirst().contentText()).isEqualTo("text");
        verify(rabbit)
                .convertSendAndReceive(
                        eq(IngestTopology.INGEST_EXCHANGE),
                        eq(IngestTopology.GRABBER_READ_ROUTING_KEY),
                        any(GrabberReadCommand.class));
    }

    @Test
    void brokerFailureIsAnExplicitUnavailableStatus() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        when(rabbit.convertSendAndReceive(
                        eq(IngestTopology.INGEST_EXCHANGE),
                        eq(IngestTopology.GRABBER_READ_ROUTING_KEY),
                        any(GrabberReadCommand.class)))
                .thenThrow(new AmqpException("down"));
        RabbitGrabberReadGateway gateway = new RabbitGrabberReadGateway(rabbit);

        assertThatThrownBy(() -> gateway.resolve(UUID.randomUUID(), null, List.of("club")))
                .isInstanceOf(GrabberReadException.class)
                .hasMessage("Сервис чтения VK недоступен");
    }
}
