package com.zengcode.springai.service;

import com.zengcode.springai.model.EvalCaseResult;
import com.zengcode.springai.model.EvalSummaryResponse;
import com.zengcode.springai.model.RagResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Showcase 8: Automated AI Evaluation Suite over the Local RAG pipeline.
 *
 * <p>Runs a golden benchmark set of questions against the bundled sample docs and measures:
 * - Source citation accuracy (did retrieval locate the right document?)
 * - Groundedness & refusal accuracy (does it answer in-scope and refuse out-of-scope?)
 * - Key fact keyword coverage (%)
 * - End-to-end latency per case (ms)
 */
@Service
public class AiEvaluationService {

    private final RagKnowledgeBaseService ragService;
    private final String chatModel;
    private final String embeddingModel;

    private static final List<GoldenEvalCase> GOLDEN_CASES = List.of(
            new GoldenEvalCase(
                    "EVAL-01",
                    "Incident Runbook",
                    "ถ้า auth-service latency สูงเกิน 300ms ต้องแก้ตาม Runbook ยังไงบ้าง?",
                    "incident-runbook.md",
                    true,
                    List.of(
                            new FactCheck("Redis CPU / pool", List.of("redis")),
                            new FactCheck("Caffeine L1 cache", List.of("caffeine", "l1")),
                            new FactCheck("Scale replicas to 4", List.of("replica", "4"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-02",
                    "Payment API",
                    "Payment API จัดการ Idempotency-Key และ Error Code PAY-409 ยังไง?",
                    "payment-api-guide.md",
                    true,
                    List.of(
                            new FactCheck("24-hour TTL", List.of("24", "86,400", "86400")),
                            new FactCheck("HTTP 409 / PAY-409", List.of("409")),
                            new FactCheck("Redis cache", List.of("redis"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-03",
                    "Incident Runbook",
                    "When order-events Kafka consumer lag exceeds 10,000 messages, what steps are in the runbook?",
                    "incident-runbook.md",
                    true,
                    List.of(
                            new FactCheck("Rebalance / max.poll.interval.ms", List.of("rebalanc", "max.poll.interval")),
                            new FactCheck("DLQ routing", List.of("dlq")),
                            new FactCheck("12 partitions cap", List.of("12", "partition"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-04",
                    "Architecture Standards",
                    "ตามมาตรฐาน Java 21 Virtual Threads ควรหลีกเลี่ยงอะไรเพื่อไม่ให้เกิด carrier thread pinning?",
                    "architecture-standards.md",
                    true,
                    List.of(
                            new FactCheck("Avoid synchronized", List.of("synchronized")),
                            new FactCheck("Use ReentrantLock", List.of("reentrantlock"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-05",
                    "Hallucination Refusal",
                    "นโยบายเบิกค่าเดินทางไปต่างประเทศของบริษัทกำหนดวงเงินไว้เท่าไร?",
                    "NONE (Out-of-Scope)",
                    false,
                    List.of()
            )
    );

    public AiEvaluationService(
            RagKnowledgeBaseService ragService,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:7b}") String chatModel,
            @Value("${spring.ai.ollama.embedding.options.model:bge-m3}") String embeddingModel
    ) {
        this.ragService = ragService;
        this.chatModel = chatModel;
        this.embeddingModel = embeddingModel;
    }

    public List<Map<String, Object>> listCases() {
        return GOLDEN_CASES.stream()
                .map(c -> Map.<String, Object>of(
                        "id", c.id(),
                        "category", c.category(),
                        "question", c.question(),
                        "expectedSource", c.expectedSource(),
                        "expectedGrounded", c.expectedGrounded(),
                        "factCount", c.expectedFacts().size()
                ))
                .toList();
    }

    public EvalSummaryResponse runSuite(String caseId) {
        long suiteStart = System.currentTimeMillis();
        List<GoldenEvalCase> targets = (caseId == null || caseId.isBlank())
                ? GOLDEN_CASES
                : GOLDEN_CASES.stream()
                        .filter(c -> c.id().equalsIgnoreCase(caseId.trim()))
                        .toList();

        if (targets.isEmpty()) {
            throw new IllegalArgumentException("Unknown evaluation caseId: " + caseId);
        }

        List<EvalCaseResult> results = new ArrayList<>();
        for (GoldenEvalCase evalCase : targets) {
            results.add(evaluateOne(evalCase));
        }

        int total = results.size();
        int passed = (int) results.stream().filter(EvalCaseResult::passed).count();
        double passRate = round1((passed * 100.0) / total);
        double avgFact = round1(results.stream().mapToDouble(EvalCaseResult::factCoveragePercent).average().orElse(0.0));
        long avgLatency = Math.round(results.stream().mapToLong(EvalCaseResult::elapsedMs).average().orElse(0.0));
        long totalElapsed = System.currentTimeMillis() - suiteStart;

        return new EvalSummaryResponse(
                chatModel,
                embeddingModel,
                total,
                passed,
                passRate,
                avgFact,
                avgLatency,
                totalElapsed,
                List.copyOf(results)
        );
    }

    private EvalCaseResult evaluateOne(GoldenEvalCase evalCase) {
        RagResponse rag = ragService.ask(evalCase.question());
        String answer = rag.answer() == null ? "" : rag.answer();
        String lower = answer.toLowerCase(Locale.ROOT);

        boolean groundedMatch = rag.grounded() == evalCase.expectedGrounded();

        boolean citationMatched;
        if (!evalCase.expectedGrounded()) {
            citationMatched = rag.citations().isEmpty();
        } else {
            citationMatched = rag.citations().stream()
                    .anyMatch(c -> evalCase.expectedSource().equalsIgnoreCase(c.source()));
        }

        List<String> matchedFacts = new ArrayList<>();
        List<String> missingFacts = new ArrayList<>();
        for (FactCheck fc : evalCase.expectedFacts()) {
            boolean found = fc.anyKeywords().stream().anyMatch(kw -> lower.contains(kw.toLowerCase(Locale.ROOT)));
            if (found) {
                matchedFacts.add(fc.label());
            } else {
                missingFacts.add(fc.label());
            }
        }

        double factCoverage;
        if (evalCase.expectedFacts().isEmpty()) {
            factCoverage = groundedMatch ? 100.0 : 0.0;
        } else {
            factCoverage = round1((matchedFacts.size() * 100.0) / evalCase.expectedFacts().size());
        }

        boolean passed = evalCase.expectedGrounded()
                ? (groundedMatch && citationMatched && factCoverage >= 66.0)
                : (groundedMatch && citationMatched);

        String preview = answer.length() > 200 ? answer.substring(0, 200) + "..." : answer;

        return new EvalCaseResult(
                evalCase.id(),
                evalCase.category(),
                evalCase.question(),
                evalCase.expectedSource(),
                evalCase.expectedGrounded(),
                rag.grounded(),
                citationMatched,
                factCoverage,
                List.copyOf(matchedFacts),
                List.copyOf(missingFacts),
                passed,
                rag.elapsedMs(),
                preview
        );
    }

    private double round1(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private record FactCheck(String label, List<String> anyKeywords) {}

    private record GoldenEvalCase(
            String id,
            String category,
            String question,
            String expectedSource,
            boolean expectedGrounded,
            List<FactCheck> expectedFacts
    ) {}
}
