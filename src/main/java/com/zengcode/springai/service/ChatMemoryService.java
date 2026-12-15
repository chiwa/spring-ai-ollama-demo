package com.zengcode.springai.service;

import com.zengcode.springai.model.MemoryChatResponse;
import com.zengcode.springai.model.MemoryMessage;
import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Showcase 6: Multi-turn Chat Memory using Spring AI's MessageWindowChatMemory
 * and MessageChatMemoryAdvisor keyed by conversationId.
 */
@Service
public class ChatMemoryService {

    private final ChatClient memoryChatClient;
    private final ChatMemory chatMemory;
    private final String activeModel;

    public ChatMemoryService(
            @Qualifier("memoryChatClient") ChatClient memoryChatClient,
            ChatMemory chatMemory,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:7b}") String activeModel
    ) {
        this.memoryChatClient = memoryChatClient;
        this.chatMemory = chatMemory;
        this.activeModel = activeModel;
    }

    public MemoryChatResponse chat(String conversationId, String message) {
        long start = System.currentTimeMillis();
        String normalizedId = normalize(conversationId);
        String reply = memoryChatClient.prompt()
                .user(message)
                .advisors(spec -> spec.param(ChatMemory.CONVERSATION_ID, normalizedId))
                .call()
                .content();
        long elapsed = System.currentTimeMillis() - start;
        List<MemoryMessage> history = getHistory(normalizedId);
        return new MemoryChatResponse(normalizedId, activeModel, reply, history.size(), history, elapsed);
    }

    public List<MemoryMessage> getHistory(String conversationId) {
        List<Message> messages = chatMemory.get(normalize(conversationId));
        if (messages == null) {
            return List.of();
        }
        return messages.stream()
                .map(m -> new MemoryMessage(
                        m.getMessageType().getValue(),
                        m.getText() == null ? "" : m.getText()
                ))
                .toList();
    }

    public void clear(String conversationId) {
        chatMemory.clear(normalize(conversationId));
    }

    private String normalize(String conversationId) {
        String trimmed = conversationId == null ? "" : conversationId.trim();
        return trimmed.isEmpty() ? "default-session" : trimmed;
    }
}
