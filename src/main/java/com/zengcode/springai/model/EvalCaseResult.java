package com.zengcode.springai.model;

import java.util.List;

public record EvalCaseResult(
        String id,
        String category,
        String question,
        String expectedSource,
        boolean expectedGrounded,
        boolean actualGrounded,
        boolean citationMatched,
        double factCoveragePercent,
        List<String> matchedFacts,
        List<String> missingFacts,
        boolean passed,
        long elapsedMs,
        String answerPreview
) {
}
