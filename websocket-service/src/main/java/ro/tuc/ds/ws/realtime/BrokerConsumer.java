package ro.tuc.ds.ws.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import ro.tuc.ds.ws.config.Json;
import ro.tuc.ds.ws.dto.ChatOutboundEvent;
import ro.tuc.ds.ws.dto.OverconsumptionEvent;

import java.nio.charset.StandardCharsets;

/** Reads this replica's private queue of the Synchronization Broker and hands the events to the WebSocket handler. */
@Component
public class BrokerConsumer {

    private static final Logger LOGGER = LoggerFactory.getLogger(BrokerConsumer.class);

    private final RealtimeHandler handler;

    public BrokerConsumer(RealtimeHandler handler) {
        this.handler = handler;
    }

    @RabbitListener(queues = "#{realtimeQueue.name}")
    public void onEvent(Message message) {
        String key = message.getMessageProperties().getReceivedRoutingKey();
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            if ("chat.outbound".equals(key)) {
                handler.deliverChat(Json.read(body, ChatOutboundEvent.class));
            } else if (key != null && key.startsWith("notification.")) {
                handler.deliverOverconsumption(Json.read(body, OverconsumptionEvent.class));
            }
        } catch (RuntimeException e) {
            // never requeue: an unreadable event would loop forever
            LOGGER.warn("[sync-broker] ignored event {} ({}): {}", key, e.getMessage(), body);
        }
    }
}
