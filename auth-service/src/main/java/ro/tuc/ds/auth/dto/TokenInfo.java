package ro.tuc.ds.auth.dto;

/** Identity behind a valid token. Returned to the WebSocket service (internal API). */
public record TokenInfo(String userId, String username, String role) {
}
