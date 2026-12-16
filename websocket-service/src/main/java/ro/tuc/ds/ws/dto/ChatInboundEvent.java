package ro.tuc.ds.ws.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** WebSocket service -> Customer Support service (routing key chat.inbound). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatInboundEvent(String messageId, String conversationId, String senderId, String senderName,
                               String senderRole, String text, String timestamp) {
}
