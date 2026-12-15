package com.zengcode.springai.service;

import com.zengcode.springai.model.MemoryChatResponse;
import com.zengcode.springai.model.MemoryMessage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Showcase 6: Multi-turn Chat Memory using Spring AI's MessageWindowChatMemory
 * and MessageChatMemoryAdvisor.
 *
 * <p>Security & Memory Hygiene:
 * - Every conversation is scoped to the caller's server-managed HttpSession owner key
 *   so one browser/client cannot read or delete another client's conversationId.
 * - Enforces an idle TTL (default 30 min) and max active session cap (default 100)
 *   with LRU eviction to prevent unbounded in-memory growth.
 */
@Service
public class ChatMemoryService {

    private final ChatClient memoryChatClient;
    private final ChatMemory chatMemory;
    private final String activeModel;
    private final int maxActiveSessions;
    private final Duration sessionTtl;
    private final Clock clock;

    // Access-ordered LRU map tracking scopedKey -> lastAccessedAt
    private final Map<String, Instant> sessionTimestamps = new LinkedHashMap<>(32, 0.75f, true);

    @Autowired
    public ChatMemoryService(
            @Qualifier("memoryChatClient") ChatClient memoryChatClient,
            ChatMemory chatMemory,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:7b}") String activeModel,
            @Value("${app.memory.max-sessions:100}") int maxActiveSessions,
            @Value("${app.memory.ttl-minutes:30}") long ttlMinutes
    ) {
        this(memoryChatClient, chatMemory, activeModel, maxActiveSessions, Duration.ofMinutes(ttlMinutes), Clock.systemUTC());
    }

    ChatMemoryService(
            ChatClient memoryChatClient,
            ChatMemory chatMemory,
            String activeModel,
            int maxActiveSessions,
            Duration sessionTtl,
            Clock clock
    ) {
        this.memoryChatClient = memoryChatClient;
        this.chatMemory = chatMemory;
        this.activeModel = activeModel;
        this.maxActiveSessions = Math.max(1, maxActiveSessions);
        this.sessionTtl = sessionTtl;
        this.clock = clock;
    }

    public MemoryChatResponse chat(String ownerId, String conversationId, String message) {
        long start = System.currentTimeMillis();
        String normalizedConversation = normalize(conversationId, "default-session");
        String scopedKey = scopedKey(ownerId, normalizedConversation);

        touchSession(scopedKey);

        String reply = memoryChatClient.prompt()
                .user(message)
                .advisors(spec -> spec.param(ChatMemory.CONVERSATION_ID, scopedKey))
                .call()
                .content();

        long elapsed = System.currentTimeMillis() - start;
        List<MemoryMessage> history = readMessages(scopedKey);
        return new MemoryChatResponse(normalizedConversation, activeModel, reply, history.size(), history, elapsed);
    }

    public List<MemoryMessage> getHistory(String ownerId, String conversationId) {
        String scopedKey = scopedKey(ownerId, normalize(conversationId, "default-session"));
        synchronized (sessionTimestamps) {
            evictExpiredLocked();
            if (!sessionTimestamps.containsKey(scopedKey)) {
                return List.of();
            }
            sessionTimestamps.put(scopedKey, clock.instant());
        }
        return readMessages(scopedKey);
    }

    public void clear(String ownerId, String conversationId) {
        String scopedKey = scopedKey(ownerId, normalize(conversationId, "default-session"));
        synchronized (sessionTimestamps) {
            sessionTimestamps.remove(scopedKey);
        }
        chatMemory.clear(scopedKey);
    }

    public int activeSessionCount() {
        synchronized (sessionTimestamps) {
            evictExpiredLocked();
            return sessionTimestamps.size();
        }
    }

    private void touchSession(String scopedKey) {
        synchronized (sessionTimestamps) {
            evictExpiredLocked();
            sessionTimestamps.put(scopedKey, clock.instant());
            while (sessionTimestamps.size() > maxActiveSessions) {
                Iterator<Map.Entry<String, Instant>> it = sessionTimestamps.entrySet().iterator();
                if (!it.hasNext()) {
                    break;
                }
                String oldestKey = it.next().getKey();
                it.remove();
                chatMemory.clear(oldestKey);
            }
        }
    }

    private void evictExpiredLocked() {
        Instant cutoff = clock.instant().minus(sessionTtl);
        Iterator<Map.Entry<String, Instant>> it = sessionTimestamps.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Instant> entry = it.next();
            if (entry.getValue().isBefore(cutoff)) {
                String expiredKey = entry.getKey();
                it.remove();
                chatMemory.clear(expiredKey);
            }
        }
    }

    private List<MemoryMessage> readMessages(String scopedKey) {
        List<Message> messages = chatMemory.get(scopedKey);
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

    private String scopedKey(String ownerId, String conversationId) {
        String owner = normalize(ownerId, "anon");
        return owner + "::" + conversationId;
    }

    private String normalize(String raw, String fallback) {
        String trimmed = raw == null ? "" : raw.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }
}
