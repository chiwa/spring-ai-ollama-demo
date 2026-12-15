package com.zengcode.springai.service;

import com.zengcode.springai.model.AgentResponse;
import com.zengcode.springai.model.ArchitectureReview;
import com.zengcode.springai.model.ChatResponse;
import com.zengcode.springai.tools.DevOpsTools;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import reactor.core.publisher.Flux;

@Service
public class AiLabService {

    private final ChatClient chatClient;
    private final String activeModel;
    private final String embeddingModel;
    private final String ollamaBaseUrl;
    private final RestClient ollamaHealthClient;

    public AiLabService(
            ChatClient chatClient,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:7b}") String activeModel,
            @Value("${spring.ai.ollama.embedding.options.model:bge-m3}") String embeddingModel,
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String ollamaBaseUrl
    ) {
        this.chatClient = chatClient;
        this.activeModel = activeModel;
        this.embeddingModel = embeddingModel;
        this.ollamaBaseUrl = ollamaBaseUrl;
        this.ollamaHealthClient = RestClient.builder()
                .baseUrl(ollamaBaseUrl)
                .build();
    }

    /**
     * 1. Standard synchronous ChatClient call.
     */
    public ChatResponse chat(String userMessage) {
        long start = System.currentTimeMillis();
        String reply = chatClient.prompt()
                .user(userMessage)
                .call()
                .content();
        long elapsed = System.currentTimeMillis() - start;
        return new ChatResponse(activeModel, reply, elapsed);
    }

    /**
     * 2. Token-by-token reactive streaming from Ollama.
     */
    public Flux<String> streamChat(String userMessage) {
        return chatClient.prompt()
                .user(userMessage)
                .stream()
                .content();
    }

    /**
     * 3. Structured Output mapped directly into a strongly-typed Java 21 Record.
     */
    public ArchitectureReview reviewArchitecture(String scenario) {
        return chatClient.prompt()
                .system("""
                        You are a Principal System Architect reviewing a proposed software architecture.
                        Respond in the same language as the input scenario (Thai or English).
                        Return a practical, realistic assessment with complexityScore between 1 and 10.
                        Keep each bullet concise.
                        """)
                .user("Review this architecture scenario:\n" + scenario)
                .call()
                .entity(ArchitectureReview.class);
    }

    /**
     * 4. Tool Calling Agent where Ollama autonomously invokes Java @Tool methods.
     */
    public AgentResponse runAgentWithTools(String userMessage) {
        long start = System.currentTimeMillis();
        DevOpsTools tools = new DevOpsTools();
        String reply = chatClient.prompt()
                .system("""
                        You are a helpful Backend & DevOps Operations AI Agent.
                        Always use the provided Java tools to look up current system time, simulated (mock) service health, simulated (mock) order status, or SLA downtime instead of guessing.
                        Answer clearly in the same language as the user's request (Thai or English).
                        """)
                .user(userMessage)
                .tools(tools)
                .call()
                .content();
        long elapsed = System.currentTimeMillis() - start;
        return new AgentResponse(activeModel, reply, tools.getInvokedTools(), elapsed);
    }

    /**
     * Live health probe against local Ollama API (/api/tags) using exact model:tag comparison.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> checkStatus() {
        try {
            Map<String, Object> tags = ollamaHealthClient.get()
                    .uri("/api/tags")
                    .retrieve()
                    .body(Map.class);
            List<Map<String, Object>> rawModels = tags != null
                    ? (List<Map<String, Object>>) tags.getOrDefault("models", List.of())
                    : List.of();
            List<String> installedModels = rawModels.stream()
                    .map(m -> String.valueOf(m.getOrDefault("name", "")))
                    .toList();
            return Map.of(
                    "ollamaReachable", true,
                    "baseUrl", ollamaBaseUrl,
                    "configuredModel", activeModel,
                    "modelInstalled", installedModels.stream().anyMatch(m -> matchesOllamaModel(m, activeModel)),
                    "embeddingModel", embeddingModel,
                    "embeddingModelInstalled", installedModels.stream().anyMatch(m -> matchesOllamaModel(m, embeddingModel)),
                    "installedModels", installedModels
            );
        } catch (Exception ex) {
            return Map.of(
                    "ollamaReachable", false,
                    "baseUrl", ollamaBaseUrl,
                    "configuredModel", activeModel,
                    "modelInstalled", false,
                    "embeddingModel", embeddingModel,
                    "embeddingModelInstalled", false,
                    "error", ex.getMessage() == null ? "Cannot connect to Ollama" : ex.getMessage()
            );
        }
    }

    /**
     * Exact model:tag comparison following Ollama's default ":latest" tag rule.
     * Example: configured "qwen2.5:7b" matches ONLY "qwen2.5:7b" (never "qwen2.5:7b-instruct"),
     * while configured "bge-m3" matches "bge-m3" or "bge-m3:latest".
     */
    static boolean matchesOllamaModel(String installedName, String configuredName) {
        if (installedName == null || configuredName == null) {
            return false;
        }
        String installed = installedName.trim().toLowerCase(Locale.ROOT);
        String configured = configuredName.trim().toLowerCase(Locale.ROOT);
        if (configured.isEmpty()) {
            return false;
        }
        if (configured.contains(":")) {
            return installed.equals(configured);
        }
        return installed.equals(configured) || installed.equals(configured + ":latest");
    }
}
