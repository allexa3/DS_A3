package ro.tuc.ds.auth.controller;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.tuc.ds.auth.dto.TokenInfo;
import ro.tuc.ds.auth.security.AuthenticatedUser;
import ro.tuc.ds.auth.service.AuthService;

import java.util.Optional;

/**
 * Service-to-service token check used by the WebSocket service: a browser cannot attach an Authorization header to a
 * WebSocket handshake, so the token arrives in the first frame and the WebSocket service asks this endpoint whether it
 * is valid. Like /internal/credentials it has no route in the reverse proxy (reachable only inside the Docker network).
 */
@Hidden
@RestController
@RequestMapping("/internal/token")
public class InternalTokenController {

    private static final String BEARER = "Bearer ";

    private final AuthService service;

    public InternalTokenController(AuthService service) {
        this.service = service;
    }

    @GetMapping("/validate")
    public ResponseEntity<TokenInfo> validate(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization == null || !authorization.startsWith(BEARER)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Optional<AuthenticatedUser> user = service.authenticate(authorization.substring(BEARER.length()).trim());
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        AuthenticatedUser u = user.get();
        return ResponseEntity.ok(new TokenInfo(u.userId().toString(), u.username(), u.role().name()));
    }
}
