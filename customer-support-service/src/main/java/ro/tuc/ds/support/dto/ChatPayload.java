package ro.tuc.ds.support.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One chat message as delivered to the browsers. senderRole = CLIENT | ADMIN | BOT (rules) | AI (LLM). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatPayload(String id, String conversationId, String senderId, String senderName, String senderRole,
                          String text, String timestamp) {
}
