package com.zengcode.springai.model;

import java.util.List;

public record EvalSummaryResponse(
        String chatModel,
        String embeddingModel,
        String evaluationDisclaimer,
        int totalCases,
        int passedCases,
        double heuristicPassRatePercent,
        double avgKeywordCoveragePercent,
        long avgLatencyMs,
        long totalElapsedMs,
        List<EvalCaseResult> results
) {
}
