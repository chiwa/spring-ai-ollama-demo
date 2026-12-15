package com.zengcode.springai.model;

public record ChatResponse(
        String model,
        String reply,
        long elapsedMs
) {
}
