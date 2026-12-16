package ro.tuc.ds.ws.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import ro.tuc.ds.ws.auth.AuthClient;
import ro.tuc.ds.ws.config.Json;
import ro.tuc.ds.ws.dto.AuthInfo;
import ro.tuc.ds.ws.dto.ChatInboundEvent;
import ro.tuc.ds.ws.dto.ChatOutboundEvent;
import ro.tuc.ds.ws.dto.ChatPayload;
import ro.tuc.ds.ws.dto.Frame;
import ro.tuc.ds.ws.dto.OverconsumptionEvent;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Transport layer of the real-time features. It owns the persistent connections of this replica and
 * <ul>
 *   <li>authenticates every connection (first frame must be {@code AUTH} with the JWT),</li>
 *   <li>turns {@code CHAT} frames into {@code chat.inbound} events for the Customer Support service,</li>
 *   <li>delivers {@code chat.outbound} events and overconsumption notifications to the right local sessions.</li>
 * </ul>
 * It contains no support logic: who answers, rules and AI live in the Customer Support service.
 */
@Component
public class RealtimeHandler extends TextWebSocketHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(RealtimeHandler.class);
    private static final int MAX_FRAME_CHARS = 4500;
    private static final int MAX_CHAT_CHARS = 1000;
    private static final int RATE_LIMIT = 10;            // chat messages ...
    private static final long RATE_WINDOW_MS = 10_000;   // ... per 10 seconds per connection

    /** State of one connection. {@code user} is null until the AUTH frame was accepted. */
    private static final class Conn {
        final WebSocketSession session;
        volatile AuthInfo user;
        long windowStart = System.currentTimeMillis();
        int inWindow;

        Conn(WebSocketSession session) {
            this.session = session;
        }
    }

    private final Map<String, Conn> connections = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ws-auth-timeout");
        t.setDaemon(true);
        return t;
    });

    private final AuthClient auth;
    private final RabbitTemplate rabbit;
    private final TopicExchange exchange;
    private final long authTimeoutSeconds;

    public RealtimeHandler(AuthClient auth, RabbitTemplate rabbit, TopicExchange syncExchange,
                           @Value("${app.ws.auth-timeout-seconds}") long authTimeoutSeconds) {
        this.auth = auth;
        this.rabbit = rabbit;
        this.exchange = syncExchange;
        this.authTimeoutSeconds = authTimeoutSeconds;
    }

    // ------------------------------------------------------------------ connection life cycle
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Conn conn = new Conn(session);
        connections.put(session.getId(), conn);
        timer.schedule(() -> {
            if (conn.user == null) {
                LOGGER.info("[ws] {} closed: no AUTH frame within {} s", session.getId(), authTimeoutSeconds);
                close(session, CloseStatus.POLICY_VIOLATION);
            }
        }, authTimeoutSeconds, TimeUnit.SECONDS);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Conn conn = connections.remove(session.getId());
        if (conn != null && conn.user != null) {
            LOGGER.info("[ws] {} ({}) disconnected, {} connection(s) on this replica", conn.user.username(), conn.user.role(), connections.size());
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        LOGGER.debug("[ws] transport error on {}: {}", session.getId(), exception.getMessage());
        close(session, CloseStatus.SERVER_ERROR);
    }

    // ------------------------------------------------------------------ frames from the browser
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Conn conn = connections.get(session.getId());
        if (conn == null) {
            return;
        }
        String payload = message.getPayload();
        if (payload.length() > MAX_FRAME_CHARS) {
            close(session, CloseStatus.TOO_BIG_TO_PROCESS);
            return;
        }
        Frame frame;
        try {
            frame = Json.read(payload, Frame.class);
        } catch (RuntimeException e) {
            send(conn, error("Malformed frame"));
            return;
        }
        if (frame == null || frame.type() == null) {
            send(conn, error("Missing frame type"));
            return;
        }
        if (conn.user == null) {
            authenticate(conn, frame);
            return;
        }
        switch (frame.type()) {
            case "CHAT" -> chat(conn, frame);
            case "PING" -> send(conn, Json.write(Map.of("type", "PONG")));
            case "AUTH" -> send(conn, error("Already authenticated"));
            default -> send(conn, error("Unknown frame type"));
        }
    }

    private void authenticate(Conn conn, Frame frame) {
        if (!"AUTH".equals(frame.type())) {
            send(conn, error("Authenticate first"));
            close(conn.session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        AuthInfo info = auth.validate(frame.token()).orElse(null);
        if (info == null) {
            send(conn, error("Invalid or expired token"));
            close(conn.session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        conn.user = info;
        send(conn, Json.write(Map.of("type", "AUTH_OK", "userId", info.userId(), "username", info.username(), "role", info.role())));
        LOGGER.info("[ws] {} ({}) connected, {} connection(s) on this replica", info.username(), info.role(), connections.size());
    }

    private void chat(Conn conn, Frame frame) {
        long now = System.currentTimeMillis();
        if (now - conn.windowStart > RATE_WINDOW_MS) {
            conn.windowStart = now;
            conn.inWindow = 0;
        }
        if (++conn.inWindow > RATE_LIMIT) {
            send(conn, error("Too many messages, slow down"));
            return;
        }
        String text = frame.text() == null ? "" : frame.text().strip();
        if (text.isEmpty()) {
            return;
        }
        if (text.length() > MAX_CHAT_CHARS) {
            send(conn, error("Message too long (max " + MAX_CHAT_CHARS + " characters)"));
            return;
        }
        AuthInfo user = conn.user;
        String conversationId;
        if (user.isAdmin()) {
            conversationId = asUuid(frame.to());
            if (conversationId == null) {
                send(conn, error("An administrator must address a client (field 'to')"));
                return;
            }
        } else {
            conversationId = user.userId();   // a client can only write in its own conversation, whatever 'to' says
        }
        ChatInboundEvent event = new ChatInboundEvent(UUID.randomUUID().toString(), conversationId, user.userId(),
                user.username(), user.isAdmin() ? "ADMIN" : "CLIENT", text, Instant.now().toString());
        try {
            rabbit.convertAndSend(exchange.getName(), "chat.inbound", Json.write(event));
        } catch (RuntimeException e) {
            LOGGER.error("[ws] could not forward the chat message: {}", e.getMessage());
            send(conn, error("Chat is temporarily unavailable"));
        }
    }

    private static String asUuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value.trim()).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ events from the brokers
    /** A chat message produced by the Customer Support service: deliver it to the addressed local sessions. */
    public void deliverChat(ChatOutboundEvent event) {
        ChatPayload message = event.message();
        if (message == null) {
            return;
        }
        String frame = Json.write(Map.of("type", "CHAT", "message", message));
        int sent = broadcast(frame, user ->
                (event.toUsers() != null && event.toUsers().contains(user.userId())) || (event.toAdmins() && user.isAdmin()));
        LOGGER.debug("[ws] chat message {} delivered to {} local session(s)", message.id(), sent);
    }

    /** Overconsumption alert: the owner of the device and every administrator. */
    public void deliverOverconsumption(OverconsumptionEvent event) {
        String text = String.format("Overconsumption: \"%s\" used %.2f kWh in the hour starting %s (maximum %.2f kWh).",
                event.deviceName(), event.totalKwh(), event.hourStart(), event.maxConsumption());
        String frame = Json.write(Map.of("type", "NOTIFICATION", "kind", "OVERCONSUMPTION", "message", text, "data", event));
        int sent = broadcast(frame, user -> user.isAdmin() || user.userId().equalsIgnoreCase(String.valueOf(event.userId())));
        LOGGER.info("[ws] overconsumption of device {} pushed to {} local session(s)", event.deviceId(), sent);
    }

    private int broadcast(String frame, Predicate<AuthInfo> recipient) {
        int count = 0;
        for (Conn conn : connections.values()) {
            AuthInfo user = conn.user;
            if (user != null && recipient.test(user) && send(conn, frame)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------ helpers
    /** A session accepts only one writer at a time, and a broker thread and a handler thread may write together. */
    private boolean send(Conn conn, String json) {
        WebSocketSession session = conn.session;
        try {
            synchronized (session) {
                if (!session.isOpen()) {
                    return false;
                }
                session.sendMessage(new TextMessage(json));
            }
            return true;
        } catch (Exception e) {
            LOGGER.debug("[ws] send to {} failed: {}", session.getId(), e.getMessage());
            close(session, CloseStatus.SERVER_ERROR);
            return false;
        }
    }

    private static String error(String message) {
        return Json.write(Map.of("type", "ERROR", "message", message));
    }

    private static void close(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (Exception ignored) {
            // already closed
        }
    }
}
