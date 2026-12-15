package com.zengcode.springai.controller;

import com.zengcode.springai.model.AgentResponse;
import com.zengcode.springai.model.ArchitectureReview;
import com.zengcode.springai.model.ArchitectureReviewRequest;
import com.zengcode.springai.model.ChatRequest;
import com.zengcode.springai.model.ChatResponse;
import com.zengcode.springai.model.RagRequest;
import com.zengcode.springai.model.RagResponse;
import com.zengcode.springai.service.AiLabService;
import com.zengcode.springai.service.RagKnowledgeBaseService;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/ai")
public class AiLabController {

    private final AiLabService aiLabService;
    private final RagKnowledgeBaseService ragService;
    private final ExecutorService sseExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public AiLabController(AiLabService aiLabService, RagKnowledgeBaseService ragService) {
        this.aiLabService = aiLabService;
        this.ragService = ragService;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return aiLabService.checkStatus();
    }

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        return aiLabService.chat(request.message());
    }

    /**
     * Streams Ollama tokens over Server-Sent Events (SSE) using Java 21 Virtual Threads.
     * Wraps each token in JSON {"chunk":"..."} so spaces and newlines are preserved cleanly.
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String message) {
        SseEmitter emitter = new SseEmitter(180_000L);
        sseExecutor.execute(() -> {
            aiLabService.streamChat(message)
                    .subscribe(
                            chunk -> {
                                try {
                                    emitter.send(SseEmitter.event()
                                            .name("token")
                                            .data(Map.of("chunk", chunk)));
                                } catch (IOException e) {
                                    emitter.completeWithError(e);
                                }
                            },
                            emitter::completeWithError,
                            () -> {
                                try {
                                    emitter.send(SseEmitter.event().name("done").data(Map.of("done", true)));
                                    emitter.complete();
                                } catch (IOException e) {
                                    emitter.completeWithError(e);
                                }
                            }
                    );
        });
        return emitter;
    }

    @PostMapping("/review")
    public ArchitectureReview review(@Valid @RequestBody ArchitectureReviewRequest request) {
        return aiLabService.reviewArchitecture(request.scenario());
    }

    @PostMapping("/agent")
    public AgentResponse agent(@Valid @RequestBody ChatRequest request) {
        return aiLabService.runAgentWithTools(request.message());
    }

    @GetMapping("/rag/docs")
    public Map<String, Object> ragDocs() {
        return ragService.getIndexSummary();
    }

    @PostMapping("/rag")
    public RagResponse rag(@Valid @RequestBody RagRequest request) {
        return ragService.ask(request.question());
    }
}
