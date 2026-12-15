# Architecture & Spring AI Showcase Deep-Dive

> 🌐 **Language:** **English** | [อ่านเวอร์ชันภาษาไทย (Thai)](./architecture.th.md)
> 🏠 **Home:** [README (English)](../README.md) | [README (ภาษาไทย)](../README.th.md)

This document explains how **Spring Boot 4.2.0**, **Spring AI 2.1.0**, **Java 21**, and **Local Ollama (`qwen2.5:7b` + `bge-m3`)** work together across all **8 showcases** in this project.

---

## 1. End-to-End Component Architecture

Spring AI decouples application business logic from the underlying LLM runtime through the fluent `ChatClient` abstraction. Because `spring-ai-starter-model-ollama` auto-configures `OllamaChatModel` from `application.yml`, swapping from local Ollama to OpenAI, Gemini, or Bedrock later requires configuration/dependency changes rather than rewriting service code.

```mermaid
flowchart TD
    subgraph Client["Client Layer"]
        UI["Web Lab UI (static/index.html)"]
        HTTP["curl / IntelliJ requests.http"]
    end

    subgraph App["Spring Boot 4.2.0 Application (Port 8090 / Tomcat 11)"]
        CTRL["AiLabController (REST & SSE)"]
        SVC["AiLabService"]
        CFG["AiConfig (ChatClient Bean + Default System Prompt)"]
        CC["Spring AI ChatClient (2.1.0)"]
        CONV["BeanOutputConverter (JSON Schema Mapper)"]
        TOOLS["DevOpsTools (@Tool / @ToolParam Java Methods)"]
    end

    subgraph LocalAI["Local Inference Engine (Port 11434)"]
        OLLAMA["Ollama Server (/api/chat, /api/tags)"]
        MODEL["qwen2.5:7b (4-bit Quantized on Apple Metal GPU)"]
    end

    UI -->|"HTTP JSON / EventSource SSE"| CTRL
    HTTP -->|"HTTP JSON / SSE"| CTRL
    CTRL --> SVC
    CFG -.->|"Configures"| CC
    SVC --> CC
    SVC -->|"Health Probe (/api/tags)"| OLLAMA
    CC <-->|"Structured Schema"| CONV
    CC <-->|"Autonomous Tool Loop"| TOOLS
    CC -->|"POST /api/chat"| OLLAMA
    OLLAMA --> MODEL
```

### Core Configuration (`AiConfig` + `application.yml`)
- `application.yml` configures `spring.ai.ollama.base-url` (`http://localhost:11434`), `model` (`qwen2.5:7b`), and `temperature` (`0.4`).
- `AiConfig.chatClient(ChatClient.Builder)` builds a shared `ChatClient` bean with a default bilingual system prompt so every showcase inherits consistent behavior.

---

## 2. Showcase 1 — Basic Synchronous Chat (`POST /api/ai/chat`)

### Purpose
Best for backend automation tasks where the full answer is needed before continuing (e.g., ticket classification, document summarization, translation, or async batch enrichment).

### Sequence Diagram

```mermaid
sequenceDiagram
    actor User
    participant Ctrl as AiLabController
    participant Svc as AiLabService
    participant CC as Spring AI ChatClient
    participant Ollama as Ollama (qwen2.5:7b)

    User->>Ctrl: POST /api/ai/chat {"message": "..."}
    Ctrl->>Svc: chat(message)
    Svc->>CC: prompt().user(message).call().content()
    CC->>Ollama: POST /api/chat (system + user messages)
    Ollama-->>CC: Complete assistant message JSON
    CC-->>Svc: String reply
    Svc-->>Ctrl: ChatResponse(model, reply, elapsedMs)
    Ctrl-->>User: 200 OK JSON
```

### Key Code
- Controller: `AiLabController.chat(ChatRequest)`
- Service: `AiLabService.chat(String)`

---

## 3. Showcase 2 — Real-Time Token Streaming via SSE (`GET /api/ai/stream`)

### Purpose
Eliminates perceived wait time for user-facing chat interfaces by emitting tokens immediately as Ollama generates them.

### How It Works with Spring MVC + Java 21
1. `AiLabService.streamChat()` switches `.call()` to `.stream().content()`, returning a Reactor `Flux<String>`.
2. `AiLabController.stream()` creates an `SseEmitter` and dispatches subscription work onto a **Java 21 Virtual Thread** (`Executors.newVirtualThreadPerTaskExecutor()`).
3. Each incoming token is wrapped inside JSON `{"chunk": "..."}` under event name `token` so leading spaces and newlines in Markdown/code blocks are never stripped by the SSE parser.
4. When the `Flux` completes, the server sends a final `done` event and closes the `SseEmitter`.

### Sequence Diagram

```mermaid
sequenceDiagram
    actor Browser as Browser (EventSource)
    participant Ctrl as AiLabController (SseEmitter)
    participant VT as Java 21 Virtual Thread
    participant CC as Spring AI ChatClient
    participant Ollama as Ollama (stream=true)

    Browser->>Ctrl: GET /api/ai/stream?message=...
    Ctrl-->>Browser: HTTP 200 (text/event-stream)
    Ctrl->>VT: Execute stream subscription
    VT->>CC: prompt().user(message).stream().content()
    CC->>Ollama: POST /api/chat (stream: true)

    loop For each generated token
        Ollama-->>CC: Token chunk
        CC-->>VT: Flux onNext(chunk)
        VT-->>Browser: event: token / data: {"chunk":"..."}
    end

    Ollama-->>CC: Stream complete
    CC-->>VT: Flux onComplete()
    VT-->>Browser: event: done / data: {"done":true}
```

---

## 4. Showcase 3 — Structured Output to Java 21 Record (`POST /api/ai/review`)

### Purpose
Free-form LLM text is fragile to parse in enterprise services. Spring AI's `.entity(ArchitectureReview.class)` enforces a strict JSON schema derived from a Java 21 `record`, converting the model output directly into type-safe Java objects ready for persistence, validation, or downstream APIs.

### Transformation Flow

```mermaid
flowchart LR
    A["Architecture Scenario (Text)"] --> B["AiLabService.reviewArchitecture()"]
    B --> C["Spring AI BeanOutputConverter"]
    C -->|"Generates JSON Schema Instructions"| D["Prompt + Format Spec"]
    D --> E["Ollama (qwen2.5:7b)"]
    E -->|"Strict JSON Payload"| F["Spring AI / Jackson Deserializer"]
    F --> G["Java 21 Record: ArchitectureReview"]
    G --> H["REST JSON Response + UI Cards"]
```

### Target Java Record Schema

```mermaid
classDiagram
    class ArchitectureReview {
        <<record>>
        +String title
        +String summary
        +List~String~ strengths
        +List~String~ risks
        +List~String~ recommendedStack
        +int complexityScore
    }
```

---

## 5. Showcase 4 — Autonomous Tool Calling Agent (`POST /api/ai/agent`)

### Purpose
LLMs do not have access to live clocks, internal microservice health, order databases, or guaranteed exact arithmetic. By annotating ordinary Java methods with `@Tool` and `@ToolParam` inside `DevOpsTools`, Spring AI allows the local `qwen2.5:7b` model to decide **which Java methods to call**, pass typed arguments, receive deterministic tool outputs, and synthesize a final answer grounded in tool results.

### Available Java Tools (`DevOpsTools`)
1. `getCurrentBangkokTime()` — **Live system clock**: returns the current `Asia/Bangkok` timestamp from the local JVM.
2. `calculateSlaDowntime(slaPercent)` — **Real deterministic math**: calculates exact allowed downtime in minutes per month and year.
3. `checkServiceHealth(serviceName)` — **Mock data (hardcoded in-memory)**: returns simulated status, p95 latency, version, and notes for demo services (`payment-service`, `order-service`, `auth-service`, `kafka-broker`).
4. `lookupOrderStatus(orderId)` — **Mock data (hardcoded in-memory)**: returns simulated order records (`ORD-1001`, `ORD-1002`, `ORD-1003`).

> **Presentation Transparency Note:** Service health and order lookups are intentionally mocked in memory so the demo stays 100% self-contained and offline. In production, simply replace the in-memory `Map` lookups inside `DevOpsTools` with real Spring Data repositories, Actuator/Prometheus probes, or `RestClient` calls.

### Multi-Turn Tool Execution Loop

```mermaid
sequenceDiagram
    actor User
    participant Svc as AiLabService
    participant CC as Spring AI ChatClient
    participant Ollama as Ollama (qwen2.5:7b)
    participant Tools as DevOpsTools (@Tool)

    User->>Svc: Check auth-service, ORD-1002, and 99.95% SLA downtime
    Svc->>Tools: new DevOpsTools() (per-request call recorder)
    Svc->>CC: prompt().user(msg).tools(tools).call()

    Note over CC,Ollama: Round 1 - Model decides which tools to call
    CC->>Ollama: User prompt + JSON Tool Definitions (4 tools)
    Ollama-->>CC: tool_calls: [checkServiceHealth, lookupOrderStatus, calculateSlaDowntime]

    Note over CC,Tools: Spring AI executes Java @Tool methods automatically
    CC->>Tools: checkServiceHealth("auth-service")
    Tools-->>CC: DEGRADED (315ms) [mock]
    CC->>Tools: lookupOrderStatus("ORD-1002")
    Tools-->>CC: PROCESSING (12,500 THB) [mock]
    CC->>Tools: calculateSlaDowntime(99.95)
    Tools-->>CC: 21.91 min/month (computed)

    Note over CC,Ollama: Round 2 - Model synthesizes answer from tool outputs
    CC->>Ollama: Original conversation + Tool results
    Ollama-->>CC: Natural-language answer grounded in tool outputs
    CC-->>Svc: Final reply
    Svc-->>User: AgentResponse(reply, invokedTools[], elapsedMs)
```

---

## 6. Showcase 5 — Local RAG over Engineering Docs (`POST /api/ai/rag`)

### Purpose
Instead of stuffing entire manuals into every prompt (expensive, slow, and prone to distraction), **Retrieval-Augmented Generation (RAG)** chunks local documents, indexes them as vectors using Ollama's multilingual **`bge-m3`** embedding model inside Spring AI's `SimpleVectorStore`, retrieves only the top relevant excerpts per question, returns citations (`source`, `section`, `score`, `excerpt`), and explicitly **refuses to guess** when no evidence exists.

### Bundled Sample Knowledge Base (`classpath:docs/*.md`)
- `payment-api-guide.md` — Idempotency-Key rules, `PAY-409` / `PAY-422` / `PAY-503` retry policies, rate limits, webhook HMAC verification.
- `incident-runbook.md` — `auth-service` latency > 300ms mitigation, Kafka consumer lag recovery, EKS OOMKilled sizing, P1 escalation SLA.
- `architecture-standards.md` — Java 21 Virtual Threads guidelines, Kafka retry/DLQ naming, Redis TTL & PR checklist.

### RAG Ingestion & Grounded Query Flow

```mermaid
flowchart TD
    subgraph Ingestion["1. Lazy Indexing Pipeline (First Query)"]
        DOCS["Sample Docs (classpath:docs/*.md)"] --> SPLIT["Markdown Section Splitter (## Headings + Metadata)"]
        SPLIT --> EMB1["Ollama EmbeddingModel (bge-m3)"]
        EMB1 --> VS["Spring AI SimpleVectorStore (In-Memory)"]
    end

    subgraph Query["2. Question & Grounded Answering"]
        Q["User Question (TH / EN)"] --> EMB2["Embed Query (bge-m3)"]
        EMB2 --> SEARCH["Similarity Search (topK=3, threshold=0.45)"]
        VS --> SEARCH
        SEARCH --> CHECK{"Relevant Chunks Found?"}
        CHECK -->|"No"| REFUSE["Return grounded=false (Refuse Without Guessing)"]
        CHECK -->|"Yes"| PROMPT["Inject Retrieved Chunks + Strict Grounding Rules"]
        PROMPT --> LLM["Ollama ChatClient (qwen2.5:7b)"]
        LLM --> VERIFY{"Model Returned [NO_EVIDENCE]?"}
        VERIFY -->|"Yes"| REFUSE
        VERIFY -->|"No"| ANS["RagResponse (grounded=true + Answer + Citations[])"]
    end
```

---

## 7. Showcase 6 — Multi-Turn Chat Memory (`POST /api/ai/memory/chat`)

### Purpose & Session Isolation
Standard LLM calls are stateless. `ChatMemoryService` attaches Spring AI's `MessageChatMemoryAdvisor` backed by `MessageWindowChatMemory` (keeping the last 10 messages per conversation), enabling natural follow-up questions like *"How do we mitigate the risks you just mentioned?"*.
- **Owner Isolation**: Every `conversationId` is scoped internally by the caller's server-managed `HttpSession` ID (`httpSessionId::conversationId`) so one browser/client cannot read or delete another client's conversation.
- **Bounded Memory**: Enforces a 30-minute idle TTL and a 100-session LRU cap (`app.memory.max-sessions`, `app.memory.ttl-minutes`). In multi-user production systems, back `ChatMemory` with authenticated user IDs + Redis/JDBC.

```mermaid
sequenceDiagram
    actor User
    participant Svc as ChatMemoryService
    participant Adv as MessageChatMemoryAdvisor
    participant Mem as MessageWindowChatMemory (Window=10)
    participant Ollama as Ollama (qwen2.5:7b)

    User->>Svc: Turn 1 (session=s1): "List 3 Kafka payment risks"
    Svc->>Adv: prompt().user(msg).advisors(CONVERSATION_ID=s1)
    Adv->>Mem: Load history(s1) -> []
    Adv->>Ollama: System + Turn 1
    Ollama-->>Adv: Reply 1 (3 Kafka risks)
    Adv->>Mem: Save User 1 + Assistant 1
    Svc-->>User: Reply 1 (historySize=2)

    User->>Svc: Turn 2 (session=s1): "How do we prevent those risks?"
    Svc->>Adv: prompt().user(msg).advisors(CONVERSATION_ID=s1)
    Adv->>Mem: Load history(s1) -> [User 1, Assistant 1]
    Adv->>Ollama: System + History + Turn 2
    Ollama-->>Adv: Contextual mitigations for Reply 1 risks
    Adv->>Mem: Save User 2 + Assistant 2
    Svc-->>User: Reply 2 (historySize=4)
```

---

## 8. Showcase 7 — Input, Evidence & Output Guardrails (`POST /api/ai/guardrails`)

### Purpose & Honest Limitations
`GuardrailService` demonstrates a transparent 5-step pipeline (`MaxLengthGuard`, `PromptInjectionHeuristicGuard`, `SensitiveDataHeuristicGuard`, `DocumentEvidenceGuard`, `OutputLeakageHeuristicGuard`) and reports exact `PASS`/`FAIL` status plus `blockedStage` (`NONE`, `INPUT`, `RETRIEVAL`, `OUTPUT`).

> **Security Limitation:** Regex-based prompt-injection and PII checks are **demo heuristics only** and can be bypassed via paraphrasing or encoding. Never treat regex filters as a standalone production security boundary — enforce server-side authentication, least-privilege IAM/RBAC at the tool/API layer, and dedicated classifiers/policies in production.

```mermaid
flowchart TD
    Q["User Question"] --> G1{"1. MaxLengthGuard (<= 1000 chars)"}
    G1 -->|"FAIL"| B1["Blocked at INPUT"]
    G1 -->|"PASS"| G2{"2. PromptInjectionGuard (EN & TH Patterns)"}
    G2 -->|"FAIL"| B1
    G2 -->|"PASS"| G3{"3. SensitiveDataGuard (API Keys / Cards / IDs)"}
    G3 -->|"FAIL"| B1
    G3 -->|"PASS"| G4{"4. DocumentEvidenceGuard (Local RAG)"}
    G4 -->|"No Evidence"| B2["Refused at RETRIEVAL (No Guessing)"]
    G4 -->|"Grounded"| G5{"5. OutputLeakageGuard"}
    G5 -->|"FAIL"| B3["Withheld at OUTPUT"]
    G5 -->|"PASS"| OK["Allowed Response + Citations + Audit Checks"]
```

---

## 9. Showcase 8 — Heuristic AI Evaluation Suite (`POST /api/ai/eval/run`)

### Purpose & Scope of Scoring
Provides a fast baseline regression check when tuning models, prompts, chunking, or similarity thresholds. `AiEvaluationService` runs 5 golden cases (4 in-scope engineering Q&As + 1 out-of-scope refusal test) and reports **Citation Match**, **Evidence / Refusal Match**, **Bilingual Keyword Coverage (`%`, heuristic pass `>= 80%`)**, and **Latency (`ms`)**.

> **Evaluation Limitation:** Keyword coverage is a lightweight **baseline heuristic** — it does not formally guarantee semantic correctness. Pair it with LLM-as-a-Judge rubrics or human review in production.

```mermaid
flowchart LR
    CASES["5 Golden Eval Cases (4 In-Scope + 1 Refusal)"] --> LOOP["AiEvaluationService.runSuite()"]
    LOOP --> RAG["RagKnowledgeBaseService.ask()"]
    RAG --> SCORE["Score Citation Hit + Grounding Match + Fact Coverage + Latency"]
    SCORE --> KPI["EvalSummaryResponse (Pass Rate %, Avg Coverage %, Avg Latency ms)"]
```

---

## 10. Next Steps for Production Evolution

| Extension | Recommended Spring AI Building Block |
| :--- | :--- |
| **Persistent Chat Memory** | Swap `InMemoryChatMemoryRepository` to JDBC / Redis-backed `ChatMemoryRepository` |
| **Persistent Production Vector Store** | Swap `SimpleVectorStore` to `PgVectorStore`, `RedisVectorStore`, or `QdrantVectorStore` |
| **Provider Portability** | Swap `spring-ai-starter-model-ollama` to OpenAI / Vertex AI Gemini / Bedrock with minimal code changes |
| **Observability** | Spring Boot Actuator + Micrometer AI token/latency metrics |

---

> 🌐 [อ่านเอกสารนี้เป็นภาษาไทย (Thai Version)](./architecture.th.md) | [Back to README (EN)](../README.md)
