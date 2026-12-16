package ro.tuc.ds.support.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import ro.tuc.ds.support.config.Json;
import ro.tuc.ds.support.dto.ChatInboundEvent;
import ro.tuc.ds.support.service.SupportService;

import java.nio.charset.StandardCharsets;

/** Receives the chat messages typed in the browsers (through the WebSocket service). */
@Component
public class ChatInboundConsumer {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatInboundConsumer.class);

    private final SupportService support;

    public ChatInboundConsumer(SupportService support) {
        this.support = support;
    }

    @RabbitListener(queues = "${app.rabbit.chat-inbound-queue}")
    public void onChat(Message message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        LOGGER.info("[chat] message received: {}", body);
        try {
            support.handle(Json.read(body, ChatInboundEvent.class));
        } catch (RuntimeException e) {
            LOGGER.warn("[chat] rejected message ({}): {}", e.getMessage(), body);
            throw new AmqpRejectAndDontRequeueException("Invalid chat event: " + e.getMessage(), e);
        }
    }
}
