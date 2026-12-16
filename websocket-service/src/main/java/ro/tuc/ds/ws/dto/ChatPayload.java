package ro.tuc.ds.ws.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One chat message. senderRole = CLIENT | ADMIN | BOT (rule based) | AI (LLM). conversationId = the client's user id. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatPayload(String id, String conversationId, String senderId, String senderName, String senderRole,
                          String text, String timestamp) {
}
