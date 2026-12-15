package com.zengcode.springai.model;

import jakarta.validation.constraints.NotBlank;

public record GuardrailRequest(
        @NotBlank(message = "question must not be blank")
        String question
) {
}
