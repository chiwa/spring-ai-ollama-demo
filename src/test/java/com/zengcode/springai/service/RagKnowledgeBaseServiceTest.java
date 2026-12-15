package com.zengcode.springai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;

class RagKnowledgeBaseServiceTest {

    @Test
    void splitsMarkdownSectionsWithMetadata() {
        RagKnowledgeBaseService service = new RagKnowledgeBaseService(
                mock(ChatClient.class),
                mock(EmbeddingModel.class),
                "qwen2.5:7b",
                "bge-m3",
                3,
                0.45
        );

        String sample = """
                # Title

                ## Section One
                First section content.

                ## Section Two
                Second section content.
                """;

        List<Document> chunks = service.splitMarkdownBySection("sample.md", sample);
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).getMetadata())
                .containsEntry("source", "sample.md")
                .containsEntry("section", "Section One");
        assertThat(chunks.get(1).getMetadata())
                .containsEntry("source", "sample.md")
                .containsEntry("section", "Section Two");
    }
}
