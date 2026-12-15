# Production Incident Runbook (Sample Demo Doc)

> Note: Sample operations runbook bundled for local RAG demonstration.

## Auth-Service High Latency (> 300ms p95)
When `auth-service` p95 latency exceeds **300ms** for more than 3 consecutive minutes:
1. Check Redis cluster CPU and connection pool saturation (`redis.pool.active` metric). Most OAuth2 token latency spikes come from exhausted Lettuce connections or hot session keys.
2. Verify whether Redis failover occurred in the last 10 minutes using CloudWatch/Prometheus alerts.
3. If Redis CPU exceeds 85%, enable **local Caffeine L1 token-introspection cache** (`AUTH_L1_CACHE_ENABLED=true`, TTL 30 seconds) via dynamic config to shed 70% of read traffic immediately.
4. Scale `auth-service` EKS deployment from 2 to 4 replicas (`kubectl scale deploy/auth-service --replicas=4`) and notify the Platform On-Call lead if latency does not recover below 120ms within 10 minutes.

## Kafka Consumer Lag Recovery (> 10,000 messages)
When `order-events` consumer lag surpasses **10,000 messages**:
1. Inspect consumer group rebalancing logs — frequent rebalances usually indicate `max.poll.interval.ms` was exceeded by slow downstream DB writes.
2. Check if poison-pill messages are stuck retrying; verify whether failed messages are routing properly to `order-events.dlq`.
3. Scale consumer pods up to match the topic partition count (maximum 12 partitions for `order-events`). Scaling beyond partition count will leave extra pods idle.
4. Never reset offsets to `latest` in production without written approval from the Incident Commander, as that permanently drops unprocessed orders.

## EKS Pod OOMKilled & On-Call Escalation SLA
If a Java 21 Spring Boot pod restarts with `OOMKilled` (exit code 137):
- Keep `-XX:MaxRAMPercentage=75.0` so 25% of container memory remains reserved for metaspace, off-heap Netty buffers, and JVM overhead.
- Capture heap dumps only on a single isolated canary pod to avoid cascading traffic loss.
- **Escalation SLA**: Severity **P1** incidents (full payment outage or auth failure > 5%) require acknowledgment within **5 minutes** and Engineering Lead escalation within **15 minutes**.
