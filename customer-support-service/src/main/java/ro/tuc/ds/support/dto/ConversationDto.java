package ro.tuc.ds.support.dto;

/** One row of the administrator's conversation list. */
public record ConversationDto(String userId, String username, String lastMessage, String lastSenderRole, String lastAt) {
}
