# Backend Architecture Standards (Sample Demo Doc)

> Note: Sample engineering standards bundled for local RAG demonstration.

## Java 21 Virtual Threads Guidelines
Use Java 21 Virtual Threads (`spring.threads.virtual.enabled=true` or `Executors.newVirtualThreadPerTaskExecutor()`) for I/O-bound workloads such as HTTP calls, SSE streaming, and database queries.
- Avoid `synchronized` blocks wrapping blocking network/DB I/O to prevent carrier thread pinning (prefer `ReentrantLock` when locking across I/O on Java 21).
- Do NOT use Virtual Threads for CPU-intensive cryptography, video encoding, or heavy matrix math — keep those on bounded platform thread pools sized to CPU cores.

## Kafka Retry & Dead Letter Queue (DLQ) Standard
All event-driven services must follow the standard three-tier topic naming convention:
- Main topic: `<domain>.<event>.v1` (e.g., `payment.settled.v1`)
- Retry topics: `<topic>.retry-1m` and `<topic>.retry-5m`
- Dead Letter Queue: `<topic>.dlq` (retention 14 days)
Consumers must be **idempotent** because Kafka provides at-least-once delivery. Store processed `eventId` keys in PostgreSQL or Redis before committing business side effects.

## Redis Caching & Deployment Checklist
Every Redis cache entry MUST specify an explicit TTL — unbounded keys without TTL are forbidden in production.
- Reference/catalog data: TTL 15–60 minutes with randomized jitter (±10%) to avoid cache stampedes.
- Before merging any PR to `main`, require at least **1 senior code review**, passing JUnit automated tests, zero critical SonarQube security findings, and backward-compatible database migrations (expand-and-contract pattern).
