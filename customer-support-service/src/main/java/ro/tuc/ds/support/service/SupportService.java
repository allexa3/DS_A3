package ro.tuc.ds.support.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ro.tuc.ds.support.dto.ChatInboundEvent;
import ro.tuc.ds.support.dto.ChatPayload;
import ro.tuc.ds.support.entity.ChatMessage;
import ro.tuc.ds.support.llm.LlmClient;
import ro.tuc.ds.support.llm.Turn;
import ro.tuc.ds.support.messaging.ChatPublisher;
import ro.tuc.ds.support.repository.ChatMessageRepository;
import ro.tuc.ds.support.rules.RuleEngine;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Application logic of the customer support.
 * <ol>
 *   <li>Every message is stored and delivered to the client's sessions and to the administrators, together with the
 *       user identifier (the conversation id).</li>
 *   <li>A message of a client is answered automatically: first by the rules, then, if no rule matches, by the LLM.</li>
 *   <li>Human takeover: while an administrator has written in the conversation during the last few minutes, the LLM and
 *       the "forwarded" fallback stay silent so the bot does not talk over the administrator (rules still answer).</li>
 * </ol>
 * The service keeps no state in memory, so any replica can handle any message.
 */
@Service
public class SupportService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SupportService.class);
    static final String BOT_ID = "support-bot";
    static final String FALLBACK = "Thanks for your message. I could not answer it automatically, so it was forwarded to an "
            + "administrator who will reply in this chat.";

    private final ChatMessageRepository repository;
    private final ChatPublisher publisher;
    private final RuleEngine rules;
    private final LlmClient llm;
    private final long takeoverMinutes;

    public SupportService(ChatMessageRepository repository, ChatPublisher publisher, RuleEngine rules, LlmClient llm,
                          @Value("${app.support.admin-takeover-minutes}") long takeoverMinutes) {
        this.repository = repository;
        this.publisher = publisher;
        this.rules = rules;
        this.llm = llm;
        this.takeoverMinutes = takeoverMinutes;
    }

    public void handle(ChatInboundEvent event) {
        String id = UUID.fromString(event.messageId()).toString();
        String conversationId = UUID.fromString(event.conversationId()).toString();
        if (event.text() == null || event.text().isBlank()) {
            throw new IllegalArgumentException("empty message");
        }
        if (repository.existsById(id)) {
            LOGGER.debug("[chat] duplicate message {} ignored", id);
            return;
        }
        boolean fromAdmin = "ADMIN".equals(event.senderRole());
        String clientName = fromAdmin ? clientNameOf(conversationId) : event.senderName();
        Instant at = parse(event.timestamp());
        String text = event.text().strip();
        ChatMessage saved = repository.save(new ChatMessage(id, conversationId, clientName, event.senderId(),
                event.senderName(), fromAdmin ? "ADMIN" : "CLIENT", text, at));
        // deliver to the client's tabs (echo) and forward to the administrators, with the user identifier
        publisher.toClientAndAdmins(payload(saved));
        if (fromAdmin) {
            return;
        }
        answer(saved, clientName);
    }

    /** Rule based answer, then AI answer, then the fallback; silent while an administrator is handling the conversation. */
    private void answer(ChatMessage question, String clientName) {
        Optional<String> byRule = rules.answer(question.getBody());
        if (byRule.isPresent()) {
            reply(question, clientName, "BOT", byRule.get());
            return;
        }
        if (adminIsActive(question.getConversationId())) {
            LOGGER.debug("[chat] administrator active in {}, no automatic answer", question.getConversationId());
            return;
        }
        if (llm.enabled()) {
            Optional<String> byAi = llm.complete(history(question), question.getBody());
            if (byAi.isPresent()) {
                reply(question, clientName, "AI", byAi.get());
                return;
            }
        }
        reply(question, clientName, "BOT", FALLBACK);
    }

    private void reply(ChatMessage question, String clientName, String role, String text) {
        String name = "AI".equals(role) ? "AI Assistant" : "Support Bot";
        ChatMessage saved = repository.save(new ChatMessage(UUID.randomUUID().toString(), question.getConversationId(),
                clientName, BOT_ID, name, role, text, Instant.now()));
        publisher.toClientAndAdmins(payload(saved));
        LOGGER.info("[chat] {} answered conversation {}", role, question.getConversationId());
    }

    private boolean adminIsActive(String conversationId) {
        return repository.existsByConversationIdAndSenderRoleAndCreatedAtAfter(conversationId, "ADMIN",
                Instant.now().minus(Duration.ofMinutes(takeoverMinutes)));
    }

    /** The last few messages before the question, oldest first, as context for the LLM. */
    private List<Turn> history(ChatMessage question) {
        List<ChatMessage> recent = new ArrayList<>(repository
                .findTop6ByConversationIdAndCreatedAtBeforeOrderByCreatedAtDesc(question.getConversationId(), question.getCreatedAt()));
        Collections.reverse(recent);
        List<Turn> turns = new ArrayList<>();
        for (ChatMessage m : recent) {
            turns.add(new Turn("CLIENT".equals(m.getSenderRole()), m.getBody()));
        }
        return turns;
    }

    private String clientNameOf(String conversationId) {
        return repository.findFirstByConversationIdAndSenderRoleOrderByCreatedAtDesc(conversationId, "CLIENT")
                .map(ChatMessage::getSenderName)
                .orElse("user " + conversationId.substring(0, 8));
    }

    private static Instant parse(String timestamp) {
        try {
            return timestamp == null ? Instant.now() : Instant.parse(timestamp);
        } catch (RuntimeException e) {
            return Instant.now();
        }
    }

    public static ChatPayload payload(ChatMessage m) {
        return new ChatPayload(m.getId(), m.getConversationId(), m.getSenderId(), m.getSenderName(), m.getSenderRole(),
                m.getBody(), m.getCreatedAt().toString());
    }
}
