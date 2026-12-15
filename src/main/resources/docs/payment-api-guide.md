# Payment API Integration Guide (Sample Demo Doc)

> Note: Sample engineering documentation bundled for local RAG demonstration.

## Idempotency-Key Policy
Every `POST /v1/payments/charge` request MUST include a unique UUID v4 in the `Idempotency-Key` HTTP header.
The backend caches the idempotency record in Redis for **24 hours** (TTL = 86,400 seconds) keyed by `merchantId + idempotencyKey`.
- If the same key is retried after completion, the API returns the original cached HTTP 200 response without charging the customer twice.
- If the same key arrives while the first request is still executing (in-flight lock), the API returns HTTP **409 Conflict** with error code **`PAY-409`** (`PAYMENT_IN_PROGRESS`). Clients should wait 2 seconds and retry with exponential backoff.

## Error Codes & Retry Rules
- **`PAY-409` (HTTP 409)**: Duplicate request while an earlier transaction with the same `Idempotency-Key` is still in-flight. Safe to retry after 2 seconds.
- **`PAY-422` (HTTP 422)**: Validation failure such as negative amount, unsupported currency, or expired card. Do NOT retry automatically.
- **`PAY-503` (HTTP 503)**: Core banking settlement gateway timeout (> 8 seconds). Retry up to 3 times with backoff (1s, 3s, 7s) reusing the exact same `Idempotency-Key`.

## Rate Limits & Webhook Security
Standard merchants are limited to **300 requests/minute** per API key using a Redis sliding-window limiter. Exceeding the quota returns HTTP 429 with `Retry-After` header.
All asynchronous settlement webhooks are signed using **HMAC-SHA256** in header `X-Signature-256`. Merchants must verify the signature using constant-time comparison and reject timestamps older than **5 minutes** to prevent replay attacks. Failed webhook deliveries are retried up to **5 times** (1m, 5m, 15m, 1h, 4h) before moving to the merchant dead-letter queue.
