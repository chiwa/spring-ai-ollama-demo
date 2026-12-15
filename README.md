# Spring AI + Ollama Showcase Lab

> 🌐 **Language:** **English** | [ภาษาไทย (Thai)](./README.th.md)
> 📐 **Architecture & Mermaid Deep-Dive:** [Architecture Guide (EN)](./docs/architecture.en.md) | [คู่มือสถาปัตยกรรม (TH)](./docs/architecture.th.md)

A production-style **Java 21 + Spring Boot 4.2.0 + Spring AI 2.1.0 + Ollama (`qwen2.5:7b`)** showcase running **100% locally and offline** (zero paid API keys, zero external CDN or font requests in the Web UI).

---

## High-Level Architecture

```mermaid
flowchart LR
    U["Web Lab UI / HTTP Client"] -->|"REST & SSE (Port 8090)"| C["AiLabController (Spring MVC / Tomcat 11)"]
    C --> S["AiLabService"]
    S --> CC["Spring AI ChatClient (2.1.0)"]
    CC -->|"HTTP /api/chat"| O["Local Ollama (Port 11434)"]
    O --> M["qwen2.5:7b (Apple Metal GPU)"]
    CC <-->|"@Tool Execution Loop"| T["DevOpsTools (Java 21 Methods)"]
    S --> RAG["RagKnowledgeBaseService"]
    RAG <-->|"Embeddings (bge-m3)"| VS["SimpleVectorStore (Sample Docs)"]
    RAG --> CC
```

---

## Tech Stack

| Layer | Technology | Version |
| :--- | :--- | :--- |
| Language & Runtime | Java (Records + Virtual Threads) | Java 21 |
| Application Framework | Spring Boot (`spring-boot-starter-webmvc`) | 4.2.0 |
| AI Abstraction | Spring AI (`spring-ai-starter-model-ollama` + `spring-ai-vector-store`) | 2.1.0 |
| Local LLM Engine | Ollama | Local (`localhost:11434`) |
| Chat & Embedding Models | `qwen2.5:7b` (Chat) + `bge-m3` (Multilingual Embeddings) | Local Apple Metal GPU |
| Build & Testing | Maven + JUnit + `spring-boot-starter-webmvc-test` | Maven 3.9+ |

---

## The 5 Interactive Showcases

| # | Showcase | Endpoint | Spring AI Mechanism | What It Proves |
| :-: | :--- | :--- | :--- | :--- |
| 1 | **Basic Chat** | `POST /api/ai/chat` | `chatClient.prompt().user(...).call().content()` | Clean synchronous LLM invocation with shared default system prompt |
| 2 | **Streaming SSE** | `GET /api/ai/stream` | `chatClient.prompt().user(...).stream().content()` | Real-time token streaming via `Flux<String>`, Java 21 Virtual Threads & `SseEmitter` |
| 3 | **Structured Output** | `POST /api/ai/review` | `.call().entity(ArchitectureReview.class)` | Enforces JSON Schema and deserializes LLM output directly into a Java 21 `record` |
| 4 | **Tool Calling Agent** | `POST /api/ai/agent` | `.tools(new DevOpsTools())` + `@Tool` / `@ToolParam` | LLM autonomously invokes Java `@Tool` methods (live system clock + SLA math + in-memory **mock** service/order data) |
| 5 | **Local RAG (Docs Q&A)** | `POST /api/ai/rag` | `EmbeddingModel` (`bge-m3`) + `SimpleVectorStore` + `SearchRequest` | Retrieves only relevant doc chunks, answers with filename/section citations, and refuses to guess when evidence is missing |

> **Demo Data Note:** In `DevOpsTools`, `getCurrentBangkokTime()` reads the live local system clock and `calculateSlaDowntime()` performs exact SLA math, while `checkServiceHealth()` and `lookupOrderStatus()` intentionally use **hardcoded in-memory mock data** so the demo works self-contained offline without external databases or clusters.

👉 See full sequence diagrams and internal flows in **[Architecture & Showcase Deep-Dive (EN)](./docs/architecture.en.md)** ([ฉบับภาษาไทย](./docs/architecture.th.md)).

---

## Prerequisites

1. **Java 21+** and **Maven 3.9+**
2. **Ollama** installed and running:
   ```bash
   brew services start ollama
   ollama pull qwen2.5:7b
   ollama pull bge-m3
   ```

## Quick Start

```bash
# 1. Run unit tests (offline MockMvc tests)
mvn clean test

# 2. Start the Spring Boot 4.2 application on port 8090
mvn spring-boot:run
```

Open **http://localhost:8090** to explore all 4 showcases interactively, or execute requests from [`requests.http`](./requests.http).

---

## Quick `curl` Examples

```bash
# 0. Check Ollama connectivity & installed models
curl http://localhost:8090/api/ai/status

# 1. Basic Chat
curl -X POST http://localhost:8090/api/ai/chat \
  -H "Content-Type: application/json" \
  -d '{"message":"Explain Java Virtual Threads in 3 bullet points"}'

# 2. Streaming SSE
curl -N "http://localhost:8090/api/ai/stream?message=Summarize+Spring+AI+in+3+bullets"

# 3. Structured Output -> ArchitectureReview Java Record
curl -X POST http://localhost:8090/api/ai/review \
  -H "Content-Type: application/json" \
  -d '{"scenario":"Event-driven payment service using Spring Boot 4, Kafka, Redis, and PostgreSQL"}'

# 4. AI Agent with @Tool Calling
curl -X POST http://localhost:8090/api/ai/agent \
  -H "Content-Type: application/json" \
  -d '{"message":"Check auth-service health, lookup order ORD-1002, and calculate monthly downtime for 99.95% SLA"}'

# 5. Local RAG (Docs Q&A with Citations & Grounded Refusal)
curl http://localhost:8090/api/ai/rag/docs
curl -X POST http://localhost:8090/api/ai/rag \
  -H "Content-Type: application/json" \
  -d '{"question":"How should we mitigate auth-service latency above 300ms according to the runbook?"}'
```

---

## Project Structure

```text
spring-ai-ollama-demo/
├── README.md                              # English overview (this file)
├── README.th.md                           # Thai overview
├── docs/
│   ├── architecture.en.md                 # English architecture & Mermaid diagrams
│   └── architecture.th.md                 # Thai architecture & Mermaid diagrams
├── requests.http                          # IntelliJ HTTP Client requests
├── pom.xml                                # Spring Boot 4.2.0 + Spring AI 2.1.0
└── src/
    ├── main/
    │   ├── java/com/zengcode/springai/
    │   │   ├── SpringAiOllamaDemoApplication.java
    │   │   ├── config/AiConfig.java
    │   │   ├── controller/AiLabController.java
    │   │   ├── model/
    │   │   │   ├── AgentResponse.java
    │   │   │   ├── ArchitectureReview.java
    │   │   │   ├── ArchitectureReviewRequest.java
    │   │   │   ├── ChatRequest.java
    │   │   │   └── ChatResponse.java
    │   │   ├── service/AiLabService.java
    │   │   └── tools/DevOpsTools.java
    │   └── resources/
    │       ├── application.yml
    │       └── static/index.html
    └── test/java/com/zengcode/springai/AiLabControllerTest.java
```
