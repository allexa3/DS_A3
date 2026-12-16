package ro.tuc.ds.support.service;

import org.springframework.stereotype.Service;
import ro.tuc.ds.support.dto.ChatPayload;
import ro.tuc.ds.support.dto.ConversationDto;
import ro.tuc.ds.support.entity.ChatMessage;
import ro.tuc.ds.support.repository.ChatMessageRepository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read side used by the REST API: chat history and the administrator's conversation list. */
@Service
public class ConversationService {

    private final ChatMessageRepository repository;

    public ConversationService(ChatMessageRepository repository) {
        this.repository = repository;
    }

    /** The last 200 messages of one conversation, oldest first. */
    public List<ChatPayload> messages(String conversationId) {
        List<ChatMessage> newestFirst = new ArrayList<>(repository.findTop200ByConversationIdOrderByCreatedAtDesc(conversationId));
        Collections.reverse(newestFirst);
        List<ChatPayload> result = new ArrayList<>();
        for (ChatMessage m : newestFirst) {
            result.add(SupportService.payload(m));
        }
        return result;
    }

    /** One entry per conversation, the most recently active first. */
    public List<ConversationDto> conversations() {
        Map<String, ChatMessage> latest = new LinkedHashMap<>();
        for (ChatMessage m : repository.findLatestOfEachConversation()) {
            latest.putIfAbsent(m.getConversationId(), m);
        }
        List<ConversationDto> result = new ArrayList<>();
        for (ChatMessage m : latest.values()) {
            result.add(new ConversationDto(m.getConversationId(), m.getClientName(), m.getBody(), m.getSenderRole(),
                    m.getCreatedAt().toString()));
        }
        result.sort(Comparator.comparing(ConversationDto::lastAt).reversed());
        return result;
    }
}
