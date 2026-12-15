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
 * Showcase 8: Heuristic AI Evaluation Suite over the Local RAG pipeline.
 *
 * <p>Measures document citation hit rate, refusal accuracy, bilingual keyword coverage (%),
 * and end-to-end latency. Clearly documented as a baseline heuristic check — NOT a semantic
 * correctness guarantee (pair with LLM-as-a-Judge or human review in production).
 */
@Service
public class AiEvaluationService {

    static final String EVALUATION_DISCLAIMER =
            "Baseline heuristic evaluation (citation match + refusal check + bilingual keyword coverage >= 80%). "
                    + "Keyword presence is NOT a formal semantic accuracy guarantee — pair with LLM-as-a-Judge or human review in production.";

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
                            new KeywordCheck("Redis CPU / pool", List.of("redis", "เรดิส")),
                            new KeywordCheck("Caffeine L1 cache", List.of("caffeine", "l1", "แคช")),
                            new KeywordCheck("Scale replicas to 4", List.of("replica", "4", "เพิ่มจำนวน", "สเกล"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-02",
                    "Payment API",
                    "Payment API จัดการ Idempotency-Key และ Error Code PAY-409 ยังไง?",
                    "payment-api-guide.md",
                    true,
                    List.of(
                            new KeywordCheck("24-hour TTL", List.of("24", "86,400", "86400", "24 ชั่วโมง")),
                            new KeywordCheck("HTTP 409 / PAY-409", List.of("409", "conflict")),
                            new KeywordCheck("Redis cache", List.of("redis", "เรดิส"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-03",
                    "Incident Runbook",
                    "When order-events Kafka consumer lag exceeds 10,000 messages, what steps are in the runbook?",
                    "incident-runbook.md",
                    true,
                    List.of(
                            new KeywordCheck("Rebalance / max.poll.interval.ms", List.of("rebalanc", "max.poll.interval", "รีบาลานซ์")),
                            new KeywordCheck("DLQ routing", List.of("dlq", "dead-letter", "dead letter")),
                            new KeywordCheck("12 partitions cap", List.of("12", "partition", "พาร์ติชัน"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-04",
                    "Architecture Standards",
                    "ตามมาตรฐาน Java 21 Virtual Threads ควรหลีกเลี่ยงอะไรเพื่อไม่ให้เกิด carrier thread pinning?",
                    "architecture-standards.md",
                    true,
                    List.of(
                            new KeywordCheck("Avoid synchronized", List.of("synchronized")),
                            new KeywordCheck("Use ReentrantLock", List.of("reentrantlock"))
                    )
            ),
            new GoldenEvalCase(
                    "EVAL-05",
                    "Refusal Check",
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
                        "expectedEvidenceFound", c.expectedEvidenceFound(),
                        "keywordCheckCount", c.expectedKeywords().size()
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
        int passed = (int) results.stream().filter(EvalCaseResult::heuristicPassed).count();
        double passRate = round1((passed * 100.0) / total);
        double avgKeyword = round1(results.stream().mapToDouble(EvalCaseResult::keywordCoveragePercent).average().orElse(0.0));
        long avgLatency = Math.round(results.stream().mapToLong(EvalCaseResult::elapsedMs).average().orElse(0.0));
        long totalElapsed = System.currentTimeMillis() - suiteStart;

        return new EvalSummaryResponse(
                chatModel,
                embeddingModel,
                EVALUATION_DISCLAIMER,
                total,
                passed,
                passRate,
                avgKeyword,
                avgLatency,
                totalElapsed,
                List.copyOf(results)
        );
    }

    private EvalCaseResult evaluateOne(GoldenEvalCase evalCase) {
        RagResponse rag = ragService.ask(evalCase.question());
        String answer = rag.answer() == null ? "" : rag.answer();
        String lower = answer.toLowerCase(Locale.ROOT);

        boolean evidenceMatch = rag.evidenceFound() == evalCase.expectedEvidenceFound();

        boolean citationMatched;
        if (!evalCase.expectedEvidenceFound()) {
            citationMatched = rag.citations().isEmpty();
        } else {
            citationMatched = rag.citations().stream()
                    .anyMatch(c -> evalCase.expectedSource().equalsIgnoreCase(c.source()));
        }

        List<String> matchedKeywords = new ArrayList<>();
        List<String> missingKeywords = new ArrayList<>();
        for (KeywordCheck kc : evalCase.expectedKeywords()) {
            boolean found = kc.anyKeywords().stream().anyMatch(kw -> lower.contains(kw.toLowerCase(Locale.ROOT)));
            if (found) {
                matchedKeywords.add(kc.label());
            } else {
                missingKeywords.add(kc.label());
            }
        }

        double keywordCoverage;
        if (evalCase.expectedKeywords().isEmpty()) {
            keywordCoverage = evidenceMatch ? 100.0 : 0.0;
        } else {
            keywordCoverage = round1((matchedKeywords.size() * 100.0) / evalCase.expectedKeywords().size());
        }

        boolean heuristicPassed = evalCase.expectedEvidenceFound()
                ? (evidenceMatch && citationMatched && keywordCoverage >= 80.0)
                : (evidenceMatch && citationMatched);

        String preview = answer.length() > 200 ? answer.substring(0, 200) + "..." : answer;

        return new EvalCaseResult(
                evalCase.id(),
                evalCase.category(),
                evalCase.question(),
                evalCase.expectedSource(),
                evalCase.expectedEvidenceFound(),
                rag.evidenceFound(),
                citationMatched,
                keywordCoverage,
                List.copyOf(matchedKeywords),
                List.copyOf(missingKeywords),
                heuristicPassed,
                rag.elapsedMs(),
                preview
        );
    }

    private double round1(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private record KeywordCheck(String label, List<String> anyKeywords) {}

    private record GoldenEvalCase(
            String id,
            String category,
            String question,
            String expectedSource,
            boolean expectedEvidenceFound,
            List<KeywordCheck> expectedKeywords
    ) {}
}
