package com.zengcode.springai.model;

import jakarta.validation.constraints.NotBlank;

public record MemoryChatRequest(
        @NotBlank(message = "conversationId must not be blank")
        String conversationId,
        @NotBlank(message = "message must not be blank")
        String message
) {
}
