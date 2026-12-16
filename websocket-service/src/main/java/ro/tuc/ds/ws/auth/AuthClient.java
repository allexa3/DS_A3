package ro.tuc.ds.ws.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ro.tuc.ds.ws.config.Json;
import ro.tuc.ds.ws.dto.AuthInfo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Validates a JWT with the Authorization Service (internal endpoint, not routed by the reverse proxy). The browser
 * cannot send an Authorization header when it opens a WebSocket, so the proxy cannot validate this route; the token
 * is therefore sent as the first frame and checked here, with the same rules as every REST call (signature, expiry,
 * user still exists, role read from the credential database).
 */
@Component
public class AuthClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuthClient.class);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final String url;

    public AuthClient(@Value("${app.auth.url}") String baseUrl) {
        this.url = baseUrl + "/internal/token/validate";
    }

    public Optional<AuthInfo> validate(String token) {
        if (token == null || token.isBlank() || token.length() > 4096) {
            return Optional.empty();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + token.trim())
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            return Optional.of(Json.read(response.body(), AuthInfo.class));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            LOGGER.warn("[auth] token validation failed: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
