package ro.tuc.ds.ws.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** Customer Support service -> WebSocket service (routing key chat.outbound): who must receive the message. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatOutboundEvent(ChatPayload message, List<String> toUsers, boolean toAdmins) {
}
