package com.zengcode.springai.model;

public record GuardrailCheck(
        String stage,
        String rule,
        boolean passed,
        String detail
) {
}
