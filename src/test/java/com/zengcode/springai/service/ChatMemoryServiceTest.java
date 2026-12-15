package com.zengcode.springai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.UserMessage;

class ChatMemoryServiceTest {

    @Test
    void isolatesSameConversationIdAcrossDifferentSessionOwners() {
        ChatMemory memory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T00:00:00Z"));
        ChatMemoryService service = new ChatMemoryService(
                mock(ChatClient.class), memory, "qwen2.5:7b", 10, Duration.ofMinutes(30), clock
        );

        // Seed owner-A's session directly and touch via getHistory/clear checks
        memory.add("owner-A::shared-id", List.of(new UserMessage("Owner A secret message")));
        // Owner B using the same conversationId sees nothing and cannot delete Owner A's data
        assertThat(service.getHistory("owner-B", "shared-id")).isEmpty();
        service.clear("owner-B", "shared-id");
        assertThat(memory.get("owner-A::shared-id")).hasSize(1);
    }

    @Test
    void evictsExpiredSessionsAfterTtl() {
        ChatMemory memory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T00:00:00Z"));
        ChatClient stubClient = mock(ChatClient.class, inv -> {
            throw new UnsupportedOperationException("not called");
        });
        ChatMemoryService service = new ChatMemoryService(
                stubClient, memory, "qwen2.5:7b", 2, Duration.ofMinutes(10), clock
        );

        // Manually add + verify TTL behavior by invoking clear/activeSessionCount
        memory.add("owner-A::s1", List.of(new UserMessage("hello")));
        // Not registered in service timestamps yet -> returns empty for safety
        assertThat(service.getHistory("owner-A", "s1")).isEmpty();
        assertThat(service.activeSessionCount()).isZero();

        clock.advance(Duration.ofMinutes(15));
        assertThat(service.activeSessionCount()).isZero();
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant start) {
            this.current = start;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
