package ro.tuc.ds.support.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** WebSocket service -> this service (routing key chat.inbound). conversationId = the client's user id. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatInboundEvent(String messageId, String conversationId, String senderId, String senderName,
                               String senderRole, String text, String timestamp) {
}
