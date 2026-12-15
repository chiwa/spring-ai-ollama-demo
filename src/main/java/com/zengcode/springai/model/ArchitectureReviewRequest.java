package com.zengcode.springai.model;

import jakarta.validation.constraints.NotBlank;

public record ArchitectureReviewRequest(
        @NotBlank(message = "scenario must not be blank")
        String scenario
) {
}
