package com.zengcode.springai.controller;

import com.zengcode.springai.model.AgentResponse;
import com.zengcode.springai.model.ArchitectureReview;
import com.zengcode.springai.model.ArchitectureReviewRequest;
import com.zengcode.springai.model.ChatRequest;
import com.zengcode.springai.model.ChatResponse;
import com.zengcode.springai.model.EvalSummaryResponse;
import com.zengcode.springai.model.GuardrailRequest;
import com.zengcode.springai.model.GuardrailResponse;
import com.zengcode.springai.model.MemoryChatRequest;
import com.zengcode.springai.model.MemoryChatResponse;
import com.zengcode.springai.model.MemoryMessage;
import com.zengcode.springai.model.RagRequest;
import com.zengcode.springai.model.RagResponse;
import com.zengcode.springai.service.AiEvaluationService;
import com.zengcode.springai.service.AiLabService;
import com.zengcode.springai.service.ChatMemoryService;
import com.zengcode.springai.service.GuardrailService;
import com.zengcode.springai.service.RagKnowledgeBaseService;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;

@RestController
@RequestMapping("/api/ai")
public class AiLabController {

    private final AiLabService aiLabService;
    private final RagKnowledgeBaseService ragService;
    private final ChatMemoryService chatMemoryService;
    private final GuardrailService guardrailService;
    private final AiEvaluationService evaluationService;
    private final ExecutorService sseExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public AiLabController(
            AiLabService aiLabService,
            RagKnowledgeBaseService ragService,
            ChatMemoryService chatMemoryService,
            GuardrailService guardrailService,
            AiEvaluationService evaluationService
    ) {
        this.aiLabService = aiLabService;
        this.ragService = ragService;
        this.chatMemoryService = chatMemoryService;
        this.guardrailService = guardrailService;
        this.evaluationService = evaluationService;
    }

    @PreDestroy
    public void shutdown() {
        sseExecutor.shutdownNow();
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
     * Tracks and disposes the upstream Reactor subscription when the client disconnects or times out.
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String message) {
        SseEmitter emitter = new SseEmitter(180_000L);
        AtomicReference<Disposable> subscriptionRef = new AtomicReference<>();
        AtomicBoolean cancelled = new AtomicBoolean(false);

        Runnable cancelUpstream = () -> {
            cancelled.set(true);
            Disposable d = subscriptionRef.getAndSet(null);
            if (d != null && !d.isDisposed()) {
                d.dispose();
            }
        };

        emitter.onCompletion(cancelUpstream);
        emitter.onTimeout(() -> {
            cancelUpstream.run();
            emitter.complete();
        });
        emitter.onError(ex -> cancelUpstream.run());

        sseExecutor.execute(() -> {
            if (cancelled.get()) {
                return;
            }
            Disposable disposable = aiLabService.streamChat(message)
                    .subscribe(
                            chunk -> {
                                if (cancelled.get()) {
                                    return;
                                }
                                try {
                                    emitter.send(SseEmitter.event()
                                            .name("token")
                                            .data(Map.of("chunk", chunk)));
                                } catch (IOException e) {
                                    cancelUpstream.run();
                                    emitter.completeWithError(e);
                                }
                            },
                            err -> {
                                if (!cancelled.get()) {
                                    emitter.completeWithError(err);
                                }
                            },
                            () -> {
                                if (cancelled.get()) {
                                    return;
                                }
                                try {
                                    emitter.send(SseEmitter.event().name("done").data(Map.of("done", true)));
                                    emitter.complete();
                                } catch (IOException e) {
                                    emitter.completeWithError(e);
                                }
                            }
                    );
            subscriptionRef.set(disposable);
            if (cancelled.get()) {
                cancelUpstream.run();
            }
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

    // Showcase 6: Chat Memory scoped per server-managed HttpSession (clients cannot read/delete others' sessions)
    @PostMapping("/memory/chat")
    public MemoryChatResponse memoryChat(@Valid @RequestBody MemoryChatRequest request, HttpSession session) {
        return chatMemoryService.chat(session.getId(), request.conversationId(), request.message());
    }

    @GetMapping("/memory/{conversationId}")
    public List<MemoryMessage> memoryHistory(@PathVariable String conversationId, HttpSession session) {
        return chatMemoryService.getHistory(session.getId(), conversationId);
    }

    @DeleteMapping("/memory/{conversationId}")
    public Map<String, Object> clearMemory(@PathVariable String conversationId, HttpSession session) {
        chatMemoryService.clear(session.getId(), conversationId);
        return Map.of("conversationId", conversationId, "cleared", true);
    }

    // Showcase 7: Guardrails (Demo Heuristic Input + Retrieval Evidence + Output checks)
    @PostMapping("/guardrails")
    public GuardrailResponse guardrails(@Valid @RequestBody GuardrailRequest request) {
        return guardrailService.evaluateAndAnswer(request.question());
    }

    // Showcase 8: Heuristic AI Evaluation Suite
    @GetMapping("/eval/cases")
    public List<Map<String, Object>> evalCases() {
        return evaluationService.listCases();
    }

    @PostMapping("/eval/run")
    public EvalSummaryResponse runEval(@RequestParam(required = false) String caseId) {
        return evaluationService.runSuite(caseId);
    }
}
