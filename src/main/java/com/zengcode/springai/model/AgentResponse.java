package com.zengcode.springai.model;

import java.util.List;

public record AgentResponse(
        String model,
        String reply,
        List<String> invokedTools,
        long elapsedMs
) {
}
