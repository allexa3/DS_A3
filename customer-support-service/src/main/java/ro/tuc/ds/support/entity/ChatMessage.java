package ro.tuc.ds.support.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/** A stored chat message. The id is chosen by the sender, so a redelivered event is recognised and ignored. */
@Entity
@Table(name = "chat_messages", indexes = @Index(name = "idx_chat_conversation_time", columnList = "conversation_id, created_at"))
public class ChatMessage {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    /** User id of the client the conversation belongs to. */
    @Column(name = "conversation_id", nullable = false, length = 36)
    private String conversationId;

    @Column(name = "client_name", nullable = false)
    private String clientName;

    @Column(name = "sender_id", nullable = false)
    private String senderId;

    @Column(name = "sender_name", nullable = false)
    private String senderName;

    /** CLIENT, ADMIN, BOT or AI. */
    @Column(name = "sender_role", nullable = false, length = 10)
    private String senderRole;

    @Column(name = "body", nullable = false, length = 4000)
    private String body;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public ChatMessage() {
    }

    public ChatMessage(String id, String conversationId, String clientName, String senderId, String senderName,
                       String senderRole, String body, Instant createdAt) {
        this.id = id;
        this.conversationId = conversationId;
        this.clientName = clientName;
        this.senderId = senderId;
        this.senderName = senderName;
        this.senderRole = senderRole;
        this.body = body;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public String getConversationId() { return conversationId; }
    public String getClientName() { return clientName; }
    public String getSenderId() { return senderId; }
    public String getSenderName() { return senderName; }
    public String getSenderRole() { return senderRole; }
    public String getBody() { return body; }
    public Instant getCreatedAt() { return createdAt; }
}
