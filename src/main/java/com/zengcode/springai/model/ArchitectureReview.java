package com.zengcode.springai.model;

import java.util.List;

/**
 * Strongly-typed Java 21 Record populated directly from Ollama JSON output via Spring AI Structured Output.
 */
public record ArchitectureReview(
        String title,
        String summary,
        List<String> strengths,
        List<String> risks,
        List<String> recommendedStack,
        int complexityScore
) {
}
