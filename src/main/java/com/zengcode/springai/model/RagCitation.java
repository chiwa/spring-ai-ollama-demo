package com.zengcode.springai.model;

public record RagCitation(
        String source,
        String section,
        double score,
        String excerpt
) {
}
