package ro.tuc.ds.lb.consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ro.tuc.ds.lb.config.Json;
import ro.tuc.ds.lb.ring.ConsistentHashRing;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Single consumer of the central data collection queue. For every reading it selects the Monitoring replica with a
 * consistent hash of the device id and forwards the message, unchanged, to that replica's ingest queue.
 *
 * <p>Delivery is at-least-once: the message is acknowledged on the source queue only after it was handed to the broker
 * for the ingest queue. If the forward fails the exception makes the container requeue the message; a duplicate caused
 * by a crash between the two steps is harmless because the Monitoring service ignores a reading it already stored.
 */
@Component
@EnableScheduling
public class LoadBalancer {

    private static final Logger LOGGER = LoggerFactory.getLogger(LoadBalancer.class);

    private final ConsistentHashRing ring;
    private final RabbitTemplate rabbit;
    private final String ingestPrefix;
    private final AtomicLongArray forwarded;

    public LoadBalancer(ConsistentHashRing ring, RabbitTemplate rabbit,
                        @Value("${app.lb.ingest-queue-prefix}") String ingestPrefix) {
        this.ring = ring;
        this.rabbit = rabbit;
        this.ingestPrefix = ingestPrefix;
        this.forwarded = new AtomicLongArray(ring.replicaCount() + 1);
    }

    @RabbitListener(queues = "${app.lb.source-queue}")
    public void onMeasurement(Message message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        String deviceId;
        try {
            deviceId = UUID.fromString(Json.read(body, MeasurementMessage.class).deviceId()).toString();
        } catch (RuntimeException e) {
            // malformed message: retrying cannot fix it, so it is dropped (not requeued)
            LOGGER.warn("[lb] dropped message without a valid device_id ({}): {}", e.getMessage(), body);
            throw new AmqpRejectAndDontRequeueException("Invalid measurement: " + e.getMessage(), e);
        }
        int replica = ring.replicaFor(deviceId);
        String queue = ingestPrefix + replica;
        // default exchange: the routing key is the queue name. A failure here propagates and the source message is requeued.
        rabbit.send("", queue, message);
        forwarded.incrementAndGet(replica);
        LOGGER.info("[lb] device {} -> replica {} ({})", deviceId, replica, queue);
    }

    /** Distribution of the traffic since startup, to demonstrate the balancing in the logs. */
    @Scheduled(fixedDelay = 30000, initialDelay = 30000)
    public void logDistribution() {
        StringBuilder sb = new StringBuilder("[lb] messages forwarded per replica:");
        long total = 0;
        for (int i = 1; i <= ring.replicaCount(); i++) {
            sb.append(" replica").append(i).append('=').append(forwarded.get(i));
            total += forwarded.get(i);
        }
        if (total > 0) {
            LOGGER.info("{} (total {})", sb, total);
        }
    }
}
