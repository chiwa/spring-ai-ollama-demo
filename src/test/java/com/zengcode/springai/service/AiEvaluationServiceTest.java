package com.zengcode.springai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zengcode.springai.model.EvalSummaryResponse;
import com.zengcode.springai.model.RagCitation;
import com.zengcode.springai.model.RagResponse;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiEvaluationServiceTest {

    @Test
    void scoresBilingualInScopeCaseAndOutOfScopeRefusalAccurately() {
        RagKnowledgeBaseService rag = mock(RagKnowledgeBaseService.class);
        when(rag.ask(anyString())).thenAnswer(inv -> {
            String q = inv.getArgument(0);
            if (q.contains("Virtual Threads")) {
                return new RagResponse(
                        "qwen2.5:7b",
                        "bge-m3",
                        "ควรหลีกเลี่ยง synchronized block และใช้ ReentrantLock แทน",
                        true,
                        "ok",
                        List.of(new RagCitation("architecture-standards.md", "Java 21 Virtual Threads Guidelines", 0.78, "...")),
                        120
                );
            }
            return new RagResponse("qwen2.5:7b", "bge-m3", "ไม่พบข้อมูลในเอกสาร", false, "none", List.of(), 40);
        });

        AiEvaluationService service = new AiEvaluationService(rag, "qwen2.5:7b", "bge-m3");

        EvalSummaryResponse inScope = service.runSuite("EVAL-04");
        assertThat(inScope.evaluationDisclaimer()).contains("heuristic");
        assertThat(inScope.passedCases()).isEqualTo(1);
        assertThat(inScope.avgKeywordCoveragePercent()).isEqualTo(100.0);
        assertThat(inScope.results().getFirst().citationMatched()).isTrue();

        EvalSummaryResponse refusal = service.runSuite("EVAL-05");
        assertThat(refusal.passedCases()).isEqualTo(1);
        assertThat(refusal.results().getFirst().actualEvidenceFound()).isFalse();
        assertThat(refusal.results().getFirst().heuristicPassed()).isTrue();
    }

    @Test
    void failsCaseWhenWrongSourceCitedOrInsufficientKeywordCoverage() {
        RagKnowledgeBaseService rag = mock(RagKnowledgeBaseService.class);
        when(rag.ask(anyString())).thenReturn(new RagResponse(
                "qwen2.5:7b",
                "bge-m3",
                "ควรตรวจสอบเซิร์ฟเวอร์ทั่วไป",
                true,
                "ok",
                List.of(new RagCitation("wrong-doc.md", "Other", 0.5, "...")),
                80
        ));

        AiEvaluationService service = new AiEvaluationService(rag, "qwen2.5:7b", "bge-m3");
        EvalSummaryResponse res = service.runSuite("EVAL-04");
        assertThat(res.passedCases()).isZero();
        assertThat(res.results().getFirst().citationMatched()).isFalse();
        assertThat(res.results().getFirst().heuristicPassed()).isFalse();
    }

    @Test
    void rejectsUnknownCaseId() {
        AiEvaluationService service = new AiEvaluationService(mock(RagKnowledgeBaseService.class), "qwen2.5:7b", "bge-m3");
        assertThatThrownBy(() -> service.runSuite("EVAL-999"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("EVAL-999");
    }
}
