package com.zengcode.springai.model;

import java.util.List;

public record RagResponse(
        String chatModel,
        String embeddingModel,
        String answer,
        boolean grounded,
        List<RagCitation> citations,
        long elapsedMs
) {
}
