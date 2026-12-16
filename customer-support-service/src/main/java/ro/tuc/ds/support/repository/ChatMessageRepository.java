package ro.tuc.ds.support.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import ro.tuc.ds.support.entity.ChatMessage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, String> {

    /** Newest first; the caller reverses the list. */
    List<ChatMessage> findTop200ByConversationIdOrderByCreatedAtDesc(String conversationId);

    List<ChatMessage> findTop6ByConversationIdAndCreatedAtBeforeOrderByCreatedAtDesc(String conversationId, Instant before);

    Optional<ChatMessage> findFirstByConversationIdAndSenderRoleOrderByCreatedAtDesc(String conversationId, String senderRole);

    boolean existsByConversationIdAndSenderRoleAndCreatedAtAfter(String conversationId, String senderRole, Instant after);

    /** The newest message of every conversation (one row per conversation, apart from exact timestamp ties). */
    @Query("select m from ChatMessage m where m.createdAt = "
            + "(select max(m2.createdAt) from ChatMessage m2 where m2.conversationId = m.conversationId)")
    List<ChatMessage> findLatestOfEachConversation();
}
