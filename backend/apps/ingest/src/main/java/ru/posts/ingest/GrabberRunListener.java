package ru.posts.ingest;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import ru.posts.grabber.dispatch.GrabberRunWorker;
import ru.posts.messaging.ingest.GrabberRunCommand;
import ru.posts.messaging.topology.IngestTopology;

@Component
public class GrabberRunListener {

    private static final Logger log = LoggerFactory.getLogger(GrabberRunListener.class);

    private final GrabberRunWorker worker;

    public GrabberRunListener(GrabberRunWorker worker) {
        this.worker = worker;
    }

    @RabbitListener(queues = IngestTopology.GRABBER_QUEUE, ackMode = "MANUAL")
    public void onMessage(
            GrabberRunCommand command, Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag)
            throws IOException {
        log.info(
                "Processing grabber run ruleId={} runId={} trigger={}",
                command.ruleId(),
                command.runId(),
                command.trigger());
        try {
            worker.handle(command);
            channel.basicAck(deliveryTag, false);
        } catch (RuntimeException ex) {
            log.warn("Grabber run not committed runId={}", command.runId());
            channel.basicNack(deliveryTag, false, true);
        }
    }
}
