package com.zengcode.springai;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zengcode.springai.controller.AiLabController;
import com.zengcode.springai.model.AgentResponse;
import com.zengcode.springai.model.ArchitectureReview;
import com.zengcode.springai.model.ChatResponse;
import com.zengcode.springai.service.AiLabService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AiLabController.class)
class AiLabControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AiLabService aiLabService;

    @Test
    void statusEndpointReturnsOllamaHealth() throws Exception {
        when(aiLabService.checkStatus()).thenReturn(Map.of(
                "ollamaReachable", true,
                "configuredModel", "qwen2.5:7b",
                "modelInstalled", true
        ));

        mockMvc.perform(get("/api/ai/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ollamaReachable").value(true))
                .andExpect(jsonPath("$.configuredModel").value("qwen2.5:7b"));
    }

    @Test
    void chatEndpointValidatesAndReturnsResponse() throws Exception {
        when(aiLabService.chat("Hello")).thenReturn(new ChatResponse("qwen2.5:7b", "Hi from Ollama", 120));

        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Hello\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Hi from Ollama"));

        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reviewEndpointReturnsStructuredRecord() throws Exception {
        ArchitectureReview review = new ArchitectureReview(
                "Order Platform",
                "Clean event-driven architecture",
                List.of("Decoupled services"),
                List.of("Eventual consistency"),
                List.of("Spring Boot", "Kafka"),
                7
        );
        when(aiLabService.reviewArchitecture("Kafka order system")).thenReturn(review);

        mockMvc.perform(post("/api/ai/review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenario\":\"Kafka order system\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Order Platform"))
                .andExpect(jsonPath("$.complexityScore").value(7));
    }

    @Test
    void agentEndpointReturnsInvokedTools() throws Exception {
        when(aiLabService.runAgentWithTools("Check payment-service"))
                .thenReturn(new AgentResponse(
                        "qwen2.5:7b",
                        "payment-service is UP (42ms)",
                        List.of("checkServiceHealth(payment-service) -> UP (42ms)"),
                        350
                ));

        mockMvc.perform(post("/api/ai/agent")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Check payment-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invokedTools[0]").value("checkServiceHealth(payment-service) -> UP (42ms)"));
    }
}
