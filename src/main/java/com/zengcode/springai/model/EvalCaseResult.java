package com.zengcode.springai.model;

import java.util.List;

public record EvalCaseResult(
        String id,
        String category,
        String question,
        String expectedSource,
        boolean expectedEvidenceFound,
        boolean actualEvidenceFound,
        boolean citationMatched,
        double keywordCoveragePercent,
        List<String> matchedKeywords,
        List<String> missingKeywords,
        boolean heuristicPassed,
        long elapsedMs,
        String answerPreview
) {
}
