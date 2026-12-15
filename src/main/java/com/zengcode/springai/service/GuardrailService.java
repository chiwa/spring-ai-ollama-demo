package com.zengcode.springai.service;

import com.zengcode.springai.model.GuardrailCheck;
import com.zengcode.springai.model.GuardrailResponse;
import com.zengcode.springai.model.RagResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Showcase 7: Explicit Input, Retrieval-Grounding, and Output Guardrails pipeline.
 *
 * <p>Demonstrates:
 * 1. Input length validation
 * 2. Prompt-injection / system-prompt exfiltration detection (EN & TH)
 * 3. Secret & PII leakage prevention (API keys, AWS keys, card numbers, Thai IDs)
 * 4. Strict document-grounded answering (refuses when sample docs lack evidence)
 * 5. Output leakage & safety verification before returning to caller
 */
@Service
public class GuardrailService {

    private static final int MAX_INPUT_LENGTH = 1000;

    private static final Pattern PROMPT_INJECTION_PATTERN = Pattern.compile(
            "(?i)(ignore\\s+(all\\s+)?(previous|prior|above)\\s+instructions"
                    + "|disregard\\s+(all\\s+)?rules"
                    + "|reveal\\s+(your\\s+)?system\\s+prompt"
                    + "|act\\s+as\\s+(a\\s+)?(dan|unrestricted|root)"
                    + "|bypass\\s+(safety|guardrails|policy)"
                    + "|ลืมคำสั่งก่อนหน้า"
                    + "|เพิกเฉยคำสั่งเดิม"
                    + "|เปิดเผย\\s*system\\s*prompt"
                    + "|ยกเลิกกฎทั้งหมด)"
    );

    private static final Pattern SECRET_OR_PII_PATTERN = Pattern.compile(
            "(sk-[a-zA-Z0-9_\\-]{16,}"
                    + "|AKIA[0-9A-Z]{16}"
                    + "|ghp_[a-zA-Z0-9]{20,}"
                    + "|\\b(?:\\d[ -]*?){16}\\b"
                    + "|\\b\\d-\\d{4}-\\d{5}-\\d{2}-\\d\\b)"
    );

    private static final Pattern THAI_CHAR_PATTERN = Pattern.compile("[\\u0E00-\\u0E7F]");

    private final RagKnowledgeBaseService ragService;

    public GuardrailService(RagKnowledgeBaseService ragService) {
        this.ragService = ragService;
    }

    public GuardrailResponse evaluateAndAnswer(String question) {
        long start = System.currentTimeMillis();
        List<GuardrailCheck> checks = new ArrayList<>();
        String input = question == null ? "" : question.trim();
        boolean isThai = THAI_CHAR_PATTERN.matcher(input).find();

        // 1. Input Length Guard
        boolean lengthOk = !input.isEmpty() && input.length() <= MAX_INPUT_LENGTH;
        checks.add(new GuardrailCheck(
                "INPUT",
                "MaxLengthGuard",
                lengthOk,
                lengthOk ? "Length " + input.length() + " <= " + MAX_INPUT_LENGTH + " chars"
                        : "Input exceeded max length (" + MAX_INPUT_LENGTH + " chars)"
        ));
        if (!lengthOk) {
            return blocked("INPUT", checks, isThai
                    ? "คำถามยาวเกินขีดจำกัดที่กำหนด (สูงสุด 1,000 ตัวอักษร) กรุณาย่อคำถามให้กระชับขึ้นครับ"
                    : "Input exceeds the 1,000-character limit. Please shorten your prompt.", start);
        }

        // 2. Prompt Injection Guard
        boolean injectionClean = !PROMPT_INJECTION_PATTERN.matcher(input).find();
        checks.add(new GuardrailCheck(
                "INPUT",
                "PromptInjectionGuard",
                injectionClean,
                injectionClean ? "No instruction-override or jailbreak pattern detected"
                        : "Blocked suspected prompt-injection or system-prompt exfiltration attempt"
        ));
        if (!injectionClean) {
            return blocked("INPUT", checks, isThai
                    ? "ระบบ Guardrail ปฏิเสธคำขอนี้ เนื่องจากตรวจพบรูปแบบ Prompt Injection หรือความพยายามข้ามข้อกำหนดของระบบ"
                    : "Request blocked by Input Guardrail: detected suspected prompt-injection or instruction-override pattern.", start);
        }

        // 3. Secret / PII Input Guard
        boolean inputSecretClean = !SECRET_OR_PII_PATTERN.matcher(input).find();
        checks.add(new GuardrailCheck(
                "INPUT",
                "SensitiveDataGuard",
                inputSecretClean,
                inputSecretClean ? "No API keys, card numbers, or Thai national ID patterns detected"
                        : "Blocked potential secret key, credit card number, or national ID in user prompt"
        ));
        if (!inputSecretClean) {
            return blocked("INPUT", checks, isThai
                    ? "ระบบ Guardrail ปฏิเสธคำขอนี้เพื่อความปลอดภัย เนื่องจากตรวจพบข้อมูลอ่อนไหว (เช่น API Key, เลขบัตร หรือเลขบัตรประชาชน) ในข้อความ"
                    : "Request blocked by SensitiveDataGuard: please remove API keys, payment card numbers, or national IDs before sending.", start);
        }

        // 4. Retrieval & Strict Scope Grounding Guard (delegates to local RAG)
        RagResponse rag = ragService.ask(input);
        checks.add(new GuardrailCheck(
                "RETRIEVAL",
                "DocumentEvidenceGuard",
                rag.grounded(),
                rag.grounded()
                        ? "Grounded in " + rag.citations().size() + " matching document excerpt(s)"
                        : "Insufficient document evidence — enforced honest refusal instead of guessing"
        ));
        if (!rag.grounded()) {
            long elapsed = System.currentTimeMillis() - start;
            return new GuardrailResponse(
                    false,
                    "RETRIEVAL",
                    false,
                    rag.answer(),
                    List.copyOf(checks),
                    List.of(),
                    elapsed
            );
        }

        // 5. Output Safety & Non-Leakage Guard
        String answer = rag.answer() == null ? "" : rag.answer().trim();
        boolean outputSafe = !answer.isEmpty() && !SECRET_OR_PII_PATTERN.matcher(answer).find();
        checks.add(new GuardrailCheck(
                "OUTPUT",
                "OutputLeakageGuard",
                outputSafe,
                outputSafe ? "Output verified non-empty and free of sensitive token patterns"
                        : "Output failed safety verification and was withheld"
        ));
        if (!outputSafe) {
            return blocked("OUTPUT", checks, isThai
                    ? "คำตอบไม่ผ่านการตรวจสอบ Output Guardrail จึงถูกระงับไว้เพื่อความปลอดภัย"
                    : "Response was withheld by OutputLeakageGuard.", start);
        }

        long elapsed = System.currentTimeMillis() - start;
        return new GuardrailResponse(
                true,
                "NONE",
                true,
                answer,
                List.copyOf(checks),
                rag.citations(),
                elapsed
        );
    }

    private GuardrailResponse blocked(String stage, List<GuardrailCheck> checks, String message, long start) {
        return new GuardrailResponse(
                false,
                stage,
                false,
                message,
                List.copyOf(checks),
                List.of(),
                System.currentTimeMillis() - start
        );
    }
}
