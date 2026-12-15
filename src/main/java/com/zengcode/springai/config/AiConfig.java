package com.zengcode.springai.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

    private static final String DEFAULT_SYSTEM_PROMPT = """
            You are a helpful, concise Senior Java & System Architecture assistant running locally via Spring AI and Ollama.
            Respond in the same language as the user's message (Thai or English).
            Keep explanations clear, practical, and technically accurate.
            """;

    @Bean
    ChatClient chatClient(ChatClient.Builder builder) {
        return builder
                .defaultSystem(DEFAULT_SYSTEM_PROMPT)
                .build();
    }
}
