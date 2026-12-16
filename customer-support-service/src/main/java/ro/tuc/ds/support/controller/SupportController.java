package ro.tuc.ds.support.controller;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ro.tuc.ds.support.dto.ChatPayload;
import ro.tuc.ds.support.dto.ConversationDto;
import ro.tuc.ds.support.service.ConversationService;

import java.util.List;
import java.util.UUID;

/**
 * Chat history. Messages themselves travel over the WebSocket; REST is only used to load what was written before the
 * page was opened. X-User-Id / X-User-Role are set by the gateway after it validated the token.
 */
@RestController
@RequestMapping("/api/support")
public class SupportController {

    private final ConversationService service;

    public SupportController(ConversationService service) {
        this.service = service;
    }

    @Operation(summary = "History of the caller's own support conversation (last 200 messages)")
    @GetMapping("/messages")
    public List<ChatPayload> mine(@RequestHeader(value = "X-User-Id", required = false) String userId) {
        return service.messages(uuid(userId));
    }

    @Operation(summary = "All support conversations, most recent first (ADMIN)")
    @GetMapping("/conversations")
    public List<ConversationDto> conversations(@RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        return service.conversations();
    }

    @Operation(summary = "History of one client's conversation (ADMIN)")
    @GetMapping("/conversations/{userId}/messages")
    public List<ChatPayload> conversation(@PathVariable String userId,
                                          @RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        return service.messages(uuid(userId));
    }

    private static void requireAdmin(String role) {
        if (!"ADMIN".equalsIgnoreCase(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrators can read other conversations");
        }
    }

    private static String uuid(String value) {
        try {
            return UUID.fromString(value).toString();
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid user id");
        }
    }
}
