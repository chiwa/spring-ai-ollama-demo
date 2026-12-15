package com.zengcode.springai.model;

import java.util.List;

public record GuardrailResponse(
        boolean allowed,
        String blockedStage,
        boolean evidenceFound,
        String disclaimer,
        String answer,
        List<GuardrailCheck> checks,
        List<RagCitation> citations,
        long elapsedMs
) {
}
