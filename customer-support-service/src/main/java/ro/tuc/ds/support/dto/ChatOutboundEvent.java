package ro.tuc.ds.support.dto;

import java.util.List;

/** This service -> WebSocket service (routing key chat.outbound): the message and who must receive it. */
public record ChatOutboundEvent(ChatPayload message, List<String> toUsers, boolean toAdmins) {
}
