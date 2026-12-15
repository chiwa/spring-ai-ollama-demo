package com.zengcode.springai.model;

import java.util.List;

public record RagResponse(
        String chatModel,
        String embeddingModel,
        String answer,
        boolean evidenceFound,
        String verificationNote,
        List<RagCitation> citations,
        long elapsedMs
) {
}
