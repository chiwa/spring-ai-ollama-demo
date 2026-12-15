package com.zengcode.springai.model;

import java.util.List;

public record EvalSummaryResponse(
        String chatModel,
        String embeddingModel,
        int totalCases,
        int passedCases,
        double passRatePercent,
        double avgFactCoveragePercent,
        long avgLatencyMs,
        long totalElapsedMs,
        List<EvalCaseResult> results
) {
}
