package com.zengcode.springai.service;

import com.zengcode.springai.model.RagCitation;
import com.zengcode.springai.model.RagResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

/**
 * Showcase 5: Local RAG (Retrieval-Augmented Generation) over bundled sample engineering Markdown docs.
 *
 * <p>Uses Ollama's local embedding model (bge-m3) + Spring AI's in-memory {@link SimpleVectorStore}.
 * Returns exact document/section citations and explicitly refuses to guess when no matching excerpts are found.
 * Note: {@code evidenceFound=true} means relevant excerpts were retrieved and supplied to the model,
 * not a formal proof of factual correctness — users should always review the returned citations.
 */
@Service
public class RagKnowledgeBaseService {

    private static final Logger log = LoggerFactory.getLogger(RagKnowledgeBaseService.class);
    private static final Pattern THAI_CHAR_PATTERN = Pattern.compile("[\\u0E00-\\u0E7F]");
    private static final String NO_EVIDENCE_MARKER = "[NO_EVIDENCE]";

    private final ChatClient chatClient;
    private final SimpleVectorStore vectorStore;
    private final String chatModel;
    private final String embeddingModelName;
    private final int topK;
    private final double similarityThreshold;

    private final AtomicBoolean indexed = new AtomicBoolean(false);
    private volatile List<String> indexedFiles = List.of();
    private volatile int totalChunks = 0;

    public RagKnowledgeBaseService(
            ChatClient chatClient,
            EmbeddingModel embeddingModel,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:7b}") String chatModel,
            @Value("${spring.ai.ollama.embedding.options.model:bge-m3}") String embeddingModelName,
            @Value("${app.rag.top-k:3}") int topK,
            @Value("${app.rag.similarity-threshold:0.45}") double similarityThreshold
    ) {
        this.chatClient = chatClient;
        this.vectorStore = SimpleVectorStore.builder(embeddingModel).build();
        this.chatModel = chatModel;
        this.embeddingModelName = embeddingModelName;
        this.topK = topK;
        this.similarityThreshold = similarityThreshold;
    }

    /**
     * Loads and chunks all Markdown files in classpath:docs/*.md into SimpleVectorStore once.
     * Executed lazily on first RAG query so application startup succeeds even if Ollama is offline.
     */
    public synchronized void ensureIndexed() {
        if (indexed.get()) {
            return;
        }
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath:docs/*.md");
            List<Document> chunks = new ArrayList<>();
            List<String> files = new ArrayList<>();

            for (Resource resource : resources) {
                String filename = resource.getFilename() != null ? resource.getFilename() : "unknown.md";
                String markdown = resource.getContentAsString(StandardCharsets.UTF_8);
                List<Document> docChunks = splitMarkdownBySection(filename, markdown);
                chunks.addAll(docChunks);
                files.add(filename);
            }
            files.sort(Comparator.naturalOrder());

            if (!chunks.isEmpty()) {
                vectorStore.add(chunks);
            }
            this.indexedFiles = List.copyOf(files);
            this.totalChunks = chunks.size();
            this.indexed.set(true);
            log.info("[RAG] Indexed {} chunks from {} sample documents using embedding model '{}'",
                    totalChunks, indexedFiles.size(), embeddingModelName);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load sample RAG documents from classpath:docs/*.md", ex);
        }
    }

    public Map<String, Object> getIndexSummary() {
        List<String> availableFiles = listBundledDocFiles();
        return Map.of(
                "indexed", indexed.get(),
                "embeddingModel", embeddingModelName,
                "chatModel", chatModel,
                "topK", topK,
                "similarityThreshold", similarityThreshold,
                "totalChunks", totalChunks,
                "documents", indexed.get() ? indexedFiles : availableFiles,
                "note", "Bundled sample engineering docs in classpath:docs/*.md (in-memory SimpleVectorStore)"
        );
    }

    public RagResponse ask(String question) {
        long start = System.currentTimeMillis();
        ensureIndexed();

        SearchRequest request = SearchRequest.builder()
                .query(question)
                .topK(topK)
                .similarityThreshold(similarityThreshold)
                .build();

        List<Document> matches = vectorStore.similaritySearch(request);
        boolean isThai = isThaiText(question);

        // Guardrail 1: No chunks cleared the similarity threshold -> refuse directly without guessing
        if (matches == null || matches.isEmpty()) {
            long elapsed = System.currentTimeMillis() - start;
            return new RagResponse(
                    chatModel,
                    embeddingModelName,
                    notFoundMessage(isThai),
                    false,
                    noEvidenceNote(isThai),
                    List.of(),
                    elapsed
            );
        }

        List<RagCitation> citations = matches.stream()
                .map(this::toCitation)
                .toList();

        StringBuilder context = new StringBuilder();
        for (int i = 0; i < citations.size(); i++) {
            RagCitation c = citations.get(i);
            context.append("[").append(i + 1).append("] Source: ").append(c.source())
                    .append(" | Section: ").append(c.section()).append("\n")
                    .append(c.excerpt()).append("\n\n");
        }

        String rawAnswer = chatClient.prompt()
                .system("""
                        You are a strict RAG assistant answering ONLY from the provided documentation excerpts.
                        Rules:
                        1. Answer in the same language as the user's question (Thai or English).
                        2. Use ONLY facts explicitly stated in the provided excerpts. Do NOT invent or assume facts from general knowledge.
                        3. Mention the source filename and section name when supporting your answer.
                        4. If the provided excerpts do NOT contain enough information to answer the user's question, include the exact token [NO_EVIDENCE] at the start of your response followed by a polite explanation that the documents do not contain this information.
                        """)
                .user("""
                        Documentation Excerpts:
                        %s
                        Question:
                        %s
                        """.formatted(context, question))
                .call()
                .content();

        long elapsed = System.currentTimeMillis() - start;

        // Guardrail 2: Model signaled insufficient evidence anywhere in its answer
        if (rawAnswer == null || rawAnswer.contains(NO_EVIDENCE_MARKER)) {
            String cleanRefusal = rawAnswer == null
                    ? notFoundMessage(isThai)
                    : rawAnswer.replace(NO_EVIDENCE_MARKER, "").trim();
            if (cleanRefusal.isEmpty()) {
                cleanRefusal = notFoundMessage(isThai);
            }
            return new RagResponse(
                    chatModel,
                    embeddingModelName,
                    cleanRefusal,
                    false,
                    noEvidenceNote(isThai),
                    List.of(),
                    elapsed
            );
        }

        return new RagResponse(
                chatModel,
                embeddingModelName,
                rawAnswer.trim(),
                true,
                evidenceFoundNote(isThai),
                citations,
                elapsed
        );
    }

    private RagCitation toCitation(Document doc) {
        Map<String, Object> meta = doc.getMetadata();
        String source = String.valueOf(meta.getOrDefault("source", "unknown.md"));
        String section = String.valueOf(meta.getOrDefault("section", "Overview"));
        double score = doc.getScore() != null
                ? Math.round(doc.getScore() * 1000.0) / 1000.0
                : 0.0;
        String text = doc.getText() != null ? doc.getText().trim() : "";
        return new RagCitation(source, section, score, text);
    }

    /**
     * Splits a Markdown document cleanly by level-2 headings (## Section) so each chunk
     * preserves coherent topic context and clear citation metadata.
     */
    List<Document> splitMarkdownBySection(String filename, String markdown) {
        List<Document> docs = new ArrayList<>();
        String[] parts = markdown.split("(?m)(?=^##\\s+)", -1);
        int chunkIndex = 0;
        for (String rawPart : parts) {
            String trimmed = rawPart.trim();
            if (trimmed.isEmpty() || !trimmed.startsWith("## ")) {
                continue;
            }
            int newline = trimmed.indexOf('\n');
            String heading = newline > 0
                    ? trimmed.substring(3, newline).trim()
                    : trimmed.substring(3).trim();
            String body = newline > 0 ? trimmed.substring(newline + 1).trim() : "";
            if (body.isEmpty()) {
                continue;
            }
            String content = heading + "\n" + body;
            docs.add(new Document(content, Map.of(
                    "source", filename,
                    "section", heading,
                    "chunkIndex", chunkIndex++
            )));
        }
        return docs;
    }

    private List<String> listBundledDocFiles() {
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath:docs/*.md");
            List<String> files = new ArrayList<>();
            for (Resource r : resources) {
                if (r.getFilename() != null) {
                    files.add(r.getFilename());
                }
            }
            files.sort(Comparator.naturalOrder());
            return files;
        } catch (IOException ex) {
            return List.of();
        }
    }

    private boolean isThaiText(String text) {
        Matcher m = THAI_CHAR_PATTERN.matcher(text == null ? "" : text);
        return m.find();
    }

    private String notFoundMessage(boolean isThai) {
        if (isThai) {
            return "ไม่พบข้อมูลที่เกี่ยวข้องในเอกสารตัวอย่างของระบบ (payment-api-guide.md, incident-runbook.md, architecture-standards.md) จึงขอไม่เดาคำตอบครับ";
        }
        return "No relevant evidence was found in the indexed sample documents (payment-api-guide.md, incident-runbook.md, architecture-standards.md), so I cannot answer this question without guessing.";
    }

    private String evidenceFoundNote(boolean isThai) {
        if (isThai) {
            return "พบเอกสารตัวอย่างที่เกี่ยวข้องและแนบเป็นบริบทให้โมเดลแล้ว — กรุณาตรวจสอบข้อความอ้างอิงด้านล่างเพื่อยืนยันความถูกต้อง (ระบบไม่ได้รับรองความถูกต้องเชิงความหมาย 100%)";
        }
        return "Relevant sample documentation excerpts were retrieved and supplied as context — always verify the answer against the citations below (not a formal factual guarantee).";
    }

    private String noEvidenceNote(boolean isThai) {
        if (isThai) {
            return "ไม่พบเอกสารที่ผ่านเกณฑ์ความคล้ายคลึงหรือหลักฐานไม่เพียงพอ จึงตอบปฏิเสธแทนการเดา";
        }
        return "No document excerpts met the similarity threshold or contained sufficient evidence; refused without guessing.";
    }
}
