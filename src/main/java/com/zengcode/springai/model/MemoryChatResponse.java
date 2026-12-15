package com.zengcode.springai.model;

import java.util.List;

public record MemoryChatResponse(
        String conversationId,
        String model,
        String reply,
        int historySize,
        List<MemoryMessage> history,
        long elapsedMs
) {
}
