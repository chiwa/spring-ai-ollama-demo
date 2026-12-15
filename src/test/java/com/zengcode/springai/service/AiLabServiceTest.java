package com.zengcode.springai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

class AiLabServiceTest {

    @Test
    void matchesOllamaModelRequiresExactTagMatchWhenTagSpecified() {
        assertThat(AiLabService.matchesOllamaModel("qwen2.5:7b", "qwen2.5:7b")).isTrue();
        assertThat(AiLabService.matchesOllamaModel("qwen2.5:7b-instruct", "qwen2.5:7b")).isFalse();
        assertThat(AiLabService.matchesOllamaModel("bge-m3:latest", "bge-m3")).isTrue();
        assertThat(AiLabService.matchesOllamaModel("bge-m3", "bge-m3")).isTrue();
        assertThat(AiLabService.matchesOllamaModel("bge-m3-fp16:latest", "bge-m3")).isFalse();
    }

    @Test
    void checkStatusHandlesUnreachableOllamaGracefully() {
        AiLabService service = new AiLabService(
                mock(ChatClient.class),
                "qwen2.5:7b",
                "bge-m3",
                "http://127.0.0.1:1"
        );

        Map<String, Object> status = service.checkStatus();
        assertThat(status.get("ollamaReachable")).isEqualTo(false);
        assertThat(status.get("modelInstalled")).isEqualTo(false);
        assertThat(status.get("embeddingModelInstalled")).isEqualTo(false);
        assertThat(status.get("error")).isNotNull();
    }
}
