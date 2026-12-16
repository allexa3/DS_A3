package ro.tuc.ds.support.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import ro.tuc.ds.support.config.Json;
import ro.tuc.ds.support.dto.ChatOutboundEvent;
import ro.tuc.ds.support.dto.ChatPayload;

import java.util.List;

/** Hands the messages to the WebSocket service, which delivers them to the browsers (routing key chat.outbound). */
@Component
public class ChatPublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatPublisher.class);

    private final RabbitTemplate rabbit;
    private final TopicExchange exchange;

    public ChatPublisher(RabbitTemplate rabbit, TopicExchange syncExchange) {
        this.rabbit = rabbit;
        this.exchange = syncExchange;
    }

    /** Delivers the message to the client of the conversation and to every administrator. */
    public void toClientAndAdmins(ChatPayload message) {
        publish(new ChatOutboundEvent(message, List.of(message.conversationId()), true));
    }

    private void publish(ChatOutboundEvent event) {
        rabbit.convertAndSend(exchange.getName(), "chat.outbound", Json.write(event));
        LOGGER.debug("[sync-broker] chat.outbound {} ({})", event.message().id(), event.message().senderRole());
    }
}
