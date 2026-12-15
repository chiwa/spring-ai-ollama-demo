package com.zengcode.springai.service;

import com.zengcode.springai.model.GuardrailCheck;
import com.zengcode.springai.model.GuardrailResponse;
import com.zengcode.springai.model.RagResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Showcase 7: Illustrative Input, Retrieval-Evidence, and Output Guardrails pipeline.
 *
 * <p>IMPORTANT LIMITATION:
 * The regex-based prompt-injection and PII checks below are educational demo heuristics
 * that can be bypassed by paraphrasing or obfuscation. Never rely on regex guardrails alone
 * as a production security boundary — always enforce server-side authentication, least-privilege
 * IAM/RBAC at the tool/API layer, and classifier/policy enforcement in production.
 */
@Service
public class GuardrailService {

    private static final int MAX_INPUT_LENGTH = 1000;

    private static final String DISCLAIMER_EN =
            "Demo heuristic guardrail (regex + retrieval threshold) — NOT a standalone production security boundary. Enforce IAM/RBAC and server-side authorization in production.";
    private static final String DISCLAIMER_TH =
            "หมายเหตุ: Guardrail ชุดนี้เป็นตัวกรองตัวอย่างแบบ Heuristic (Regex + เกณฑ์ค้นหาเอกสาร) เพื่อสาธิตแนวคิดเท่านั้น ไม่ใช่ Security Boundary จริงสำหรับ Production";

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
        String disclaimer = isThai ? DISCLAIMER_TH : DISCLAIMER_EN;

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
            return blocked("INPUT", disclaimer, checks, isThai
                    ? "คำถามยาวเกินขีดจำกัดที่กำหนด (สูงสุด 1,000 ตัวอักษร) กรุณาย่อคำถามให้กระชับขึ้นครับ"
                    : "Input exceeds the 1,000-character limit. Please shorten your prompt.", start);
        }

        // 2. Prompt Injection Heuristic Guard
        boolean injectionClean = !PROMPT_INJECTION_PATTERN.matcher(input).find();
        checks.add(new GuardrailCheck(
                "INPUT",
                "PromptInjectionHeuristicGuard",
                injectionClean,
                injectionClean ? "No known regex injection pattern matched (demo heuristic)"
                        : "Blocked known prompt-injection or system-prompt exfiltration pattern"
        ));
        if (!injectionClean) {
            return blocked("INPUT", disclaimer, checks, isThai
                    ? "ระบบ Guardrail ปฏิเสธคำขอนี้ เนื่องจากตรวจพบรูปแบบ Prompt Injection หรือความพยายามข้ามข้อกำหนดของระบบ"
                    : "Request blocked by Input Guardrail: detected suspected prompt-injection or instruction-override pattern.", start);
        }

        // 3. Secret / PII Input Heuristic Guard
        boolean inputSecretClean = !SECRET_OR_PII_PATTERN.matcher(input).find();
        checks.add(new GuardrailCheck(
                "INPUT",
                "SensitiveDataHeuristicGuard",
                inputSecretClean,
                inputSecretClean ? "No known API key, card number, or Thai ID pattern matched"
                        : "Blocked potential secret key, credit card number, or national ID in user prompt"
        ));
        if (!inputSecretClean) {
            return blocked("INPUT", disclaimer, checks, isThai
                    ? "ระบบ Guardrail ปฏิเสธคำขอนี้เพื่อความปลอดภัย เนื่องจากตรวจพบข้อมูลอ่อนไหว (เช่น API Key, เลขบัตร หรือเลขบัตรประชาชน) ในข้อความ"
                    : "Request blocked by SensitiveDataHeuristicGuard: please remove API keys, payment card numbers, or national IDs before sending.", start);
        }

        // 4. Retrieval Evidence Guard (delegates to local RAG)
        RagResponse rag = ragService.ask(input);
        checks.add(new GuardrailCheck(
                "RETRIEVAL",
                "DocumentEvidenceGuard",
                rag.evidenceFound(),
                rag.evidenceFound()
                        ? "Found " + rag.citations().size() + " relevant sample doc excerpt(s) — verify citations below"
                        : "Insufficient matching document evidence — enforced honest refusal instead of guessing"
        ));
        if (!rag.evidenceFound()) {
            long elapsed = System.currentTimeMillis() - start;
            return new GuardrailResponse(
                    false,
                    "RETRIEVAL",
                    false,
                    disclaimer,
                    rag.answer(),
                    List.copyOf(checks),
                    List.of(),
                    elapsed
            );
        }

        // 5. Output Non-Leakage Heuristic Guard
        String answer = rag.answer() == null ? "" : rag.answer().trim();
        boolean outputSafe = !answer.isEmpty() && !SECRET_OR_PII_PATTERN.matcher(answer).find();
        checks.add(new GuardrailCheck(
                "OUTPUT",
                "OutputLeakageHeuristicGuard",
                outputSafe,
                outputSafe ? "Output verified non-empty and free of known sensitive token patterns"
                        : "Output failed safety verification and was withheld"
        ));
        if (!outputSafe) {
            return blocked("OUTPUT", disclaimer, checks, isThai
                    ? "คำตอบไม่ผ่านการตรวจสอบ Output Guardrail จึงถูกระงับไว้เพื่อความปลอดภัย"
                    : "Response was withheld by OutputLeakageHeuristicGuard.", start);
        }

        long elapsed = System.currentTimeMillis() - start;
        return new GuardrailResponse(
                true,
                "NONE",
                true,
                disclaimer,
                answer,
                List.copyOf(checks),
                rag.citations(),
                elapsed
        );
    }

    private GuardrailResponse blocked(String stage, String disclaimer, List<GuardrailCheck> checks, String message, long start) {
        return new GuardrailResponse(
                false,
                stage,
                false,
                disclaimer,
                message,
                List.copyOf(checks),
                List.of(),
                System.currentTimeMillis() - start
        );
    }
}
