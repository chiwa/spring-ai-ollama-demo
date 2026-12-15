# คู่มือสถาปัตยกรรมและเจาะลึก Spring AI + Ollama

> 🌐 **ภาษา / Language:** [Read in English](./architecture.en.md) | **ภาษาไทย (Thai)**
> 🏠 **หน้าหลัก:** [README (ภาษาไทย)](../README.th.md) | [README (English)](../README.md)

เอกสารนี้อธิบายการทำงานเบื้องหลังของ **Spring Boot 4.2.0**, **Spring AI 2.1.0**, **Java 21** และ **Local Ollama (`qwen2.5:7b` + `bge-m3`)** ครบทั้ง **8 Showcase** พร้อมแผนภาพ Mermaid สำหรับศึกษาและต่อยอดสู่ Production

---

## 1. สถาปัตยกรรมภาพรวม (End-to-End Component Architecture)

Spring AI ช่วยแยก Business Logic ของฝั่ง Java ออกจากตัวรัน LLM ผ่าน **`ChatClient`** โดยมี `spring-ai-starter-model-ollama` คอยทำ Auto-Configuration เชื่อมต่อกับ Ollama จากค่าใน `application.yml` ทำให้วันหน้าหากต้องการสลับไปใช้ OpenAI, Gemini หรือ AWS Bedrock สามารถปรับที่ Dependency/Config ได้โดยแทบไม่ต้องแก้โค้ด Service

```mermaid
flowchart TD
    subgraph Client["ฝั่งผู้ใช้งาน (Client Layer)"]
        UI["หน้า Web Lab UI (static/index.html)"]
        HTTP["curl / IntelliJ requests.http"]
    end

    subgraph App["แอป Spring Boot 4.2.0 (Port 8090 / Tomcat 11)"]
        CTRL["AiLabController (REST & SSE)"]
        SVC["AiLabService"]
        CFG["AiConfig (ChatClient Bean + Default System Prompt)"]
        CC["Spring AI ChatClient (2.1.0)"]
        CONV["BeanOutputConverter (สร้าง JSON Schema & แปลง Record)"]
        TOOLS["DevOpsTools (เมธอด Java ที่ติด @Tool / @ToolParam)"]
    end

    subgraph LocalAI["เครื่องรัน LLM บนเครื่อง (Port 11434)"]
        OLLAMA["Ollama Server (/api/chat, /api/tags)"]
        MODEL["qwen2.5:7b (4-bit Quantized บน Apple Metal GPU)"]
    end

    UI -->|"HTTP JSON / EventSource SSE"| CTRL
    HTTP -->|"HTTP JSON / SSE"| CTRL
    CTRL --> SVC
    CFG -.->|"กำหนดค่าเริ่มต้น"| CC
    SVC --> CC
    SVC -->|"เช็กสถานะ (/api/tags)"| OLLAMA
    CC <-->|"ตรวจสอบโครงสร้าง JSON"| CONV
    CC <-->|"ลูปเรียกเครื่องมือ Java"| TOOLS
    CC -->|"POST /api/chat"| OLLAMA
    OLLAMA --> MODEL
```

### จุดตั้งค่าหลัก (`AiConfig` + `application.yml`)
- `application.yml` กำหนด `spring.ai.ollama.base-url` (`http://localhost:11434`), `model` (`qwen2.5:7b`) และ `temperature` (`0.4`)
- `AiConfig.chatClient(ChatClient.Builder)` สร้าง `ChatClient` กลางพร้อม Default System Prompt ที่รองรับทั้งภาษาไทยและอังกฤษ

---

## 2. Showcase 1 — Basic Synchronous Chat (`POST /api/ai/chat`)

### เหมาะกับงานแบบไหน
เหมาะกับงานหลังบ้านที่ต้องการผลลัพธ์เต็มก้อนก่อนประมวลผลต่อ เช่น จัดหมวดหมู่ Ticket, สรุปรายงาน, แปลข้อความ หรือ Batch Job

### แผนภาพลำดับการทำงาน (Sequence Diagram)

```mermaid
sequenceDiagram
    actor User as ผู้ใช้งาน
    participant Ctrl as AiLabController
    participant Svc as AiLabService
    participant CC as Spring AI ChatClient
    participant Ollama as Ollama (qwen2.5:7b)

    User->>Ctrl: POST /api/ai/chat {"message": "..."}
    Ctrl->>Svc: chat(message)
    Svc->>CC: prompt().user(message).call().content()
    CC->>Ollama: POST /api/chat (system + user messages)
    Ollama-->>CC: ส่งข้อความคำตอบเต็มก้อนกลับเป็น JSON
    CC-->>Svc: String reply
    Svc-->>Ctrl: ChatResponse(model, reply, elapsedMs)
    Ctrl-->>User: 200 OK JSON
```

### จุดอ้างอิงโค้ด
- Controller: `AiLabController.chat(ChatRequest)`
- Service: `AiLabService.chat(String)`

---

## 3. Showcase 2 — Real-Time Token Streaming ผ่าน SSE (`GET /api/ai/stream`)

### เหมาะกับงานแบบไหน
เหมาะกับหน้าแชตหรือคำตอบที่มีความยาว เพื่อให้ผู้ใช้เห็นข้อความไหลขึ้นจอทันทีทีละคำโดยไม่ต้องรอจอดำจนจบ

### หลักการทำงานร่วมกับ Spring MVC + Java 21
1. `AiLabService.streamChat()` เปลี่ยนจาก `.call()` เป็น `.stream().content()` เพื่อรับกระแส Token แบบ Reactive (`Flux<String>`)
2. `AiLabController.stream()` สร้าง `SseEmitter` และรันการ subscribe บน **Java 21 Virtual Thread** (`Executors.newVirtualThreadPerTaskExecutor()`)
3. ห่อแต่ละ Token เป็น JSON `{"chunk": "..."}` ใต้ชื่ออีเวนต์ `token` เพื่อรักษาช่องว่างและการขึ้นบรรทัดใหม่ของ Markdown/Code ไม่ให้หายระหว่างส่งผ่าน SSE
4. เมื่อโมเดลสร้างคำตอบจบ เซิร์ฟเวอร์ส่งอีเวนต์ `done` และปิดการเชื่อมต่ออย่างเรียบร้อย

### แผนภาพลำดับการทำงาน (Sequence Diagram)

```mermaid
sequenceDiagram
    actor Browser as เบราว์เซอร์ (EventSource)
    participant Ctrl as AiLabController (SseEmitter)
    participant VT as Java 21 Virtual Thread
    participant CC as Spring AI ChatClient
    participant Ollama as Ollama (stream=true)

    Browser->>Ctrl: GET /api/ai/stream?message=...
    Ctrl-->>Browser: HTTP 200 (text/event-stream)
    Ctrl->>VT: สั่งรันงาน subscribe บน Virtual Thread
    VT->>CC: prompt().user(message).stream().content()
    CC->>Ollama: POST /api/chat (stream: true)

    loop ทุกครั้งที่ Ollama สร้าง Token ใหม่
        Ollama-->>CC: Token chunk
        CC-->>VT: Flux onNext(chunk)
        VT-->>Browser: event: token / data: {"chunk":"..."}
    end

    Ollama-->>CC: จบการสร้างคำตอบ
    CC-->>VT: Flux onComplete()
    VT-->>Browser: event: done / data: {"done":true}
```

---

## 4. Showcase 3 — Structured Output แปลงเข้า Java 21 Record (`POST /api/ai/review`)

### เหมาะกับงานแบบไหน
ในงาน Production ข้อความอิสระจาก LLM นำไปประมวลผลต่อยาก เมธอด `.entity(ArchitectureReview.class)` ของ Spring AI จะสร้าง JSON Schema จาก Java 21 `record` แนบไปให้โมเดล แล้วแปลง JSON ที่ตอบกลับมาเป็น Java Object แบบ Type-safe ทันที

### แผนภาพการแปลงข้อมูล (Transformation Flow)

```mermaid
flowchart LR
    A["โจทย์สถาปัตยกรรม (ข้อความ)"] --> B["AiLabService.reviewArchitecture()"]
    B --> C["Spring AI BeanOutputConverter"]
    C -->|"สร้างคำสั่งบังคับ JSON Schema"| D["Prompt + Format Spec"]
    D --> E["Ollama (qwen2.5:7b)"]
    E -->|"ส่ง JSON ตาม Schema"| F["Spring AI / Jackson Deserializer"]
    F --> G["Java 21 Record: ArchitectureReview"]
    G --> H["REST JSON Response + การ์ดบน UI"]
```

### โครงสร้าง Java Record เป้าหมาย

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

## 5. Showcase 4 — AI Agent + Tool Calling (`POST /api/ai/agent`)

### เหมาะกับงานแบบไหน
LLM ปกติไม่รู้เวลาปัจจุบัน ไม่เห็นสถานะ Microservices ในระบบ และอาจคำนวณเลขคลาดเคลื่อน การติด `@Tool` และ `@ToolParam` บนเมธอด Java ใน `DevOpsTools` ทำให้ `qwen2.5:7b` **ตัดสินใจเลือกเรียกเมธอด Java เองได้** รับผลลัพธ์จากเครื่องมือฝั่ง Java แล้วนำมาสรุปเป็นคำตอบที่ตรงตามข้อมูลที่เครื่องมือคืนกลับมา

### เครื่องมือ Java ที่เปิดให้ AI ใช้งาน (`DevOpsTools`)
1. `getCurrentBangkokTime()` — **เวลาจริงจากเครื่อง (Live Clock)**: ดึงวันเวลาปัจจุบันโซน `Asia/Bangkok` จาก JVM
2. `calculateSlaDowntime(slaPercent)` — **คำนวณจริง (Deterministic Math)**: คำนวณเวลา Downtime ที่ยอมรับได้ต่อเดือนและต่อปีจากค่า SLA
3. `checkServiceHealth(serviceName)` — **ข้อมูลจำลอง (Mock Data ในหน่วยความจำ)**: คืนสถานะ, p95 latency และเวอร์ชันจำลองของ `payment-service`, `order-service`, `auth-service`, `kafka-broker`
4. `lookupOrderStatus(orderId)` — **ข้อมูลจำลอง (Mock Data ในหน่วยความจำ)**: คืนสถานะคำสั่งซื้อจำลอง (`ORD-1001`, `ORD-1002`, `ORD-1003`)

> **หมายเหตุสำหรับผู้ชม / การนำเสนอ:** ข้อมูลสุขภาพ Service และ Order เป็น **Mock Data** ที่เขียนค้างไว้ในโค้ดเพื่อให้รันเดโมแบบ Offline ได้ 100% โดยไม่ต้องต่อฐานข้อมูลหรือคลัสเตอร์จริง เมื่อนำขึ้น Production สามารถเปลี่ยนการอ่าน `Map` ใน `DevOpsTools` ไปเรียก Database Repository, Spring Boot Actuator หรือ REST API จริงได้ทันที

### แผนภาพลูปการเรียกเครื่องมือ (Multi-Turn Tool Calling Loop)

```mermaid
sequenceDiagram
    actor User as ผู้ใช้งาน
    participant Svc as AiLabService
    participant CC as Spring AI ChatClient
    participant Ollama as Ollama (qwen2.5:7b)
    participant Tools as DevOpsTools (@Tool)

    User->>Svc: เช็ก auth-service, ออเดอร์ ORD-1002 และ SLA 99.95%
    Svc->>Tools: new DevOpsTools() (เก็บประวัติการเรียกต่อ Request)
    Svc->>CC: prompt().user(msg).tools(tools).call()

    Note over CC,Ollama: รอบที่ 1 - โมเดลวิเคราะห์และเลือกเครื่องมือที่จะเรียก
    CC->>Ollama: คำถามผู้ใช้ + JSON Tool Definitions (4 เครื่องมือ)
    Ollama-->>CC: ขอเรียก [checkServiceHealth, lookupOrderStatus, calculateSlaDowntime]

    Note over CC,Tools: Spring AI รันเมธอด Java (@Tool) ให้อัตโนมัติ
    CC->>Tools: checkServiceHealth("auth-service")
    Tools-->>CC: DEGRADED (315ms) [mock]
    CC->>Tools: lookupOrderStatus("ORD-1002")
    Tools-->>CC: PROCESSING (12,500 บาท) [mock]
    CC->>Tools: calculateSlaDowntime(99.95)
    Tools-->>CC: 21.91 นาที/เดือน (คำนวณจริง)

    Note over CC,Ollama: รอบที่ 2 - ส่งผลจากเครื่องมือให้โมเดลเรียบเรียงคำตอบ
    CC->>Ollama: บทสนทนาเดิม + ผลลัพธ์จากทุกเครื่องมือ
    Ollama-->>CC: คำตอบภาษาไทยที่อ้างอิงผลจากเครื่องมือครบถ้วน
    CC-->>Svc: ข้อความสรุปสุดท้าย
    Svc-->>User: AgentResponse(reply, invokedTools[], elapsedMs)
```

---

## 6. Showcase 5 — Local RAG ถามตอบจากเอกสารพร้อมอ้างอิง (`POST /api/ai/rag`)

### เหมาะกับงานแบบไหน
แทนที่จะยัดเอกสารทั้งหมดเข้า Prompt ทุกครั้ง **RAG (Retrieval-Augmented Generation)** จะแบ่งเอกสารตัวอย่างออกเป็นส่วนย่อย สร้าง Vector Embeddings ด้วยโมเดล **`bge-m3`** บน Ollama เก็บใน `SimpleVectorStore` ของ Spring AI แล้วดึงเฉพาะส่วนที่เกี่ยวข้องมาให้โมเดลตอบพร้อมอ้างอิง **ชื่อไฟล์, หัวข้อ และข้อความต้นฉบับ** หากไม่พบหลักฐานจะตอบตรงไปตรงมาว่าเอกสารไม่มีข้อมูลแทนการเดา

### เอกสารตัวอย่างในระบบ (`classpath:docs/*.md`)
- `payment-api-guide.md` — กฎ `Idempotency-Key`, รหัสข้อผิดพลาด `PAY-409` / `PAY-422` / `PAY-503`, Rate Limit และ Webhook HMAC
- `incident-runbook.md` — คู่มือแก้ปัญหา `auth-service` latency เกิน 300ms, Kafka consumer lag, EKS OOMKilled และ SLA การ Escalate
- `architecture-standards.md` — แนวทางใช้ Java 21 Virtual Threads, มาตรฐาน Kafka Retry/DLQ และกฎ Redis TTL

### แผนภาพขั้นตอน Ingestion และ Grounded Query (RAG Flow)

```mermaid
flowchart TD
    subgraph Ingestion["1. ขั้นตอนจัดทำดัชนีเอกสาร (Lazy Index ครั้งแรก)"]
        DOCS["เอกสารตัวอย่าง (classpath:docs/*.md)"] --> SPLIT["แบ่งตามหัวข้อ Markdown (## Section + Metadata)"]
        SPLIT --> EMB1["Ollama EmbeddingModel (bge-m3)"]
        EMB1 --> VS["Spring AI SimpleVectorStore (In-Memory)"]
    end

    subgraph Query["2. ขั้นตอนค้นหาและตอบแบบมีหลักฐาน"]
        Q["คำถามผู้ใช้ (ไทย / อังกฤษ)"] --> EMB2["แปลงคำถามเป็น Vector (bge-m3)"]
        EMB2 --> SEARCH["Similarity Search (topK=3, threshold=0.45)"]
        VS --> SEARCH
        SEARCH --> CHECK{"พบข้อความที่เกี่ยวข้องหรือไม่?"}
        CHECK -->|"ไม่พบ"| REFUSE["คืนค่า grounded=false (แจ้งว่าไม่พบข้อมูล ไม่เดา)"]
        CHECK -->|"พบ"| PROMPT["แนบเฉพาะส่วนที่ค้นเจอ + กฎห้ามเดานอกเอกสาร"]
        PROMPT --> LLM["Ollama ChatClient (qwen2.5:7b)"]
        LLM --> VERIFY{"โมเดลแจ้ง [NO_EVIDENCE] หรือไม่?"}
        VERIFY -->|"ใช่"| REFUSE
        VERIFY -->|"ไม่ใช่"| ANS["RagResponse (grounded=true + คำตอบ + Citations[])"]
    end
```

---

## 7. Showcase 6 — Chat Memory จำบริบทข้ามคำถาม (`POST /api/ai/memory/chat`)

### เหมาะกับงานแบบไหน & การแยกสิทธิ์ Session
การเรียก LLM ปกติเป็น Stateless ไม่จำคำถามก่อนหน้า `ChatMemoryService` ใช้ `MessageChatMemoryAdvisor` คู่กับ `MessageWindowChatMemory` (เก็บย้อนหลัง 10 ข้อความ) ทำให้ผู้ใช้ถามต่อยอดเช่น *"แล้วข้อเสี่ยงที่พูดถึงเมื่อกี้ ป้องกันยังไง?"* ได้อย่างเป็นธรรมชาติ
- **แยกสิทธิ์ตามเจ้าของ Session**: ผูก `conversationId` เข้ากับ `HttpSession` ของแต่ละเบราว์เซอร์ (`httpSessionId::conversationId`) เพื่อไม่ให้ผู้ใช้รายหนึ่งอ่านหรือลบแชตของผู้อื่นได้
- **จำกัดหน่วยความจำและอายุ Session**: ตั้ง TTL 30 นาที และจำกัดสูงสุด 100 sessions แบบ LRU (`app.memory.*`) เพื่อป้องกันหน่วยความจำบวม สำหรับ Production ควรผูกกับตัวตนผู้ใช้ที่ล็อกอินจริงร่วมกับ Redis/JDBC

```mermaid
sequenceDiagram
    actor User as ผู้ใช้งาน
    participant Svc as ChatMemoryService
    participant Adv as MessageChatMemoryAdvisor
    participant Mem as MessageWindowChatMemory (Window=10)
    participant Ollama as Ollama (qwen2.5:7b)

    User->>Svc: รอบ 1 (session=s1): "สรุปความเสี่ยง Kafka ในระบบ Payment 3 ข้อ"
    Svc->>Adv: prompt().user(msg).advisors(CONVERSATION_ID=s1)
    Adv->>Mem: โหลดประวัติ(s1) -> []
    Adv->>Ollama: System + คำถามรอบ 1
    Ollama-->>Adv: คำตอบรอบ 1 (ความเสี่ยง 3 ข้อ)
    Adv->>Mem: บันทึก User 1 + Assistant 1
    Svc-->>User: คำตอบรอบ 1 (historySize=2)

    User->>Svc: รอบ 2 (session=s1): "แล้วข้อเสี่ยงที่พูดถึงเมื่อกี้ ป้องกันยังไง?"
    Svc->>Adv: prompt().user(msg).advisors(CONVERSATION_ID=s1)
    Adv->>Mem: โหลดประวัติ(s1) -> [User 1, Assistant 1]
    Adv->>Ollama: System + ประวัติเดิม + คำถามรอบ 2
    Ollama-->>Adv: วิธีป้องกันที่ตรงกับความเสี่ยงในรอบ 1
    Adv->>Mem: บันทึก User 2 + Assistant 2
    Svc-->>User: คำตอบรอบ 2 (historySize=4)
```

---

## 8. Showcase 7 — Input, Evidence & Output Guardrails (`POST /api/ai/guardrails`)

### เหมาะกับงานแบบไหน & ข้อจำกัดที่ควรรู้
`GuardrailService` สาธิตการตรวจ 5 ด่านเป็นลำดับ (`MaxLengthGuard`, `PromptInjectionHeuristicGuard`, `SensitiveDataHeuristicGuard`, `DocumentEvidenceGuard`, `OutputLeakageHeuristicGuard`) พร้อมรายงานผล `PASS`/`FAIL` และจุดที่บล็อก (`NONE`, `INPUT`, `RETRIEVAL`, `OUTPUT`)

> **ข้อจำกัดด้านความปลอดภัย:** การตรวจ Prompt Injection และ PII ด้วย Regex เป็นเพียง **ตัวกรองตัวอย่างแบบ Heuristic** ซึ่งสามารถหลบเลี่ยงได้ด้วยการเปลี่ยนสำนวน ห้ามใช้เป็น Security Boundary หลักใน Production — งานจริงต้องบังคับสิทธิ์ผ่าน Auth/RBAC ฝั่งเซิร์ฟเวอร์และตัวตรวจเชิงนโยบายเพิ่มเติมเสมอ

```mermaid
flowchart TD
    Q["คำถามผู้ใช้"] --> G1{"1. MaxLengthGuard (<= 1000 ตัวอักษร)"}
    G1 -->|"FAIL"| B1["บล็อกที่ด่าน INPUT"]
    G1 -->|"PASS"| G2{"2. PromptInjectionGuard (ตรวจรูปแบบไทย & อังกฤษ)"}
    G2 -->|"FAIL"| B1
    G2 -->|"PASS"| G3{"3. SensitiveDataGuard (กัน API Key / เลขบัตร / บัตร ปชช.)"}
    G3 -->|"FAIL"| B1
    G3 -->|"PASS"| G4{"4. DocumentEvidenceGuard (ค้นหลักฐานผ่าน Local RAG)"}
    G4 -->|"ไม่พบหลักฐาน"| B2["ปฏิเสธที่ด่าน RETRIEVAL (ไม่เดาคำตอบ)"]
    G4 -->|"พบหลักฐาน"| G5{"5. OutputLeakageGuard"}
    G5 -->|"FAIL"| B3["ระงับที่ด่าน OUTPUT"]
    G5 -->|"PASS"| OK["ส่งคำตอบ + เอกสารอ้างอิง + ผลตรวจครบทุกด่าน"]
```

---

## 9. Showcase 8 — Heuristic AI Evaluation Suite (`POST /api/ai/eval/run`)

### เหมาะกับงานแบบไหน & ขอบเขตของคะแนน
ช่วยทำ Baseline Regression Check อย่างรวดเร็วเมื่อเปลี่ยนโมเดล ปรับ Prompt หรือปรับ Threshold โดย `AiEvaluationService` รันชุดคำถามมาตรฐาน 5 ข้อ (4 ข้อในเอกสาร + 1 ข้อนอกเอกสาร) แล้วรายงาน **Citation Match**, **การปฏิเสธคำถามนอกเอกสาร**, **Bilingual Keyword Coverage (`%`, เกณฑ์ผ่านเบื้องต้น `>= 80%`)** และ **Latency (`ms`)**

> **ข้อจำกัดของการประเมิน:** คะแนนนี้เป็นเพียง **Keyword Coverage เบื้องต้น (Heuristic)** ไม่ใช่การรับรองความถูกต้องเชิงความหมายของคำตอบ ในงานจริงควรใช้คู่กับ LLM-as-a-Judge หรือการตรวจโดยมนุษย์

```mermaid
flowchart LR
    CASES["Golden Eval Cases 5 ข้อ (4 ในเอกสาร + 1 นอกเอกสาร)"] --> LOOP["AiEvaluationService.runSuite()"]
    LOOP --> RAG["RagKnowledgeBaseService.ask()"]
    RAG --> SCORE["คำนวณ Citation Hit + Grounding + Fact Coverage + Latency"]
    SCORE --> KPI["EvalSummaryResponse (Pass Rate %, Avg Coverage %, Avg Latency ms)"]
```

---

## 10. แนวทางต่อยอดสู่ระบบจริง (Next Steps)

| หัวข้อต่อยอด | ส่วนประกอบของ Spring AI ที่แนะนำ |
| :--- | :--- |
| **Chat Memory แบบ Persistent** | เปลี่ยน `InMemoryChatMemoryRepository` เป็น JDBC หรือ Redis `ChatMemoryRepository` |
| **Vector Store ระดับ Production** | เปลี่ยนจาก `SimpleVectorStore` เป็น `PgVectorStore`, `RedisVectorStore` หรือ `QdrantVectorStore` |
| **สลับผู้ให้บริการ LLM** | เปลี่ยน Starter จาก Ollama ไป OpenAI / Vertex AI Gemini / Bedrock โดยคงโครง `ChatClient` เดิม |
| **Observability** | Spring Boot Actuator + Micrometer AI Metrics (วัด Token และ Latency) |

---

> 🌐 [Read this document in English](./architecture.en.md) | [กลับหน้า README (ภาษาไทย)](../README.th.md)
