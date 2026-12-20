# Communication Design

Public commands and queries use `/api/v1` REST through the gateway. Ride commands return quickly and publish durable events through an outbox; consumers update projections asynchronously. WebSocket/STOMP delivers authenticated active-trip updates; clients reconnect with last-known sequence. Background jobs handle offer expiry, reconciliation, notification retry, retention, and dead-letter replay.

Defaults: 2s internal timeout for normal reads, 5s provider timeout; exponential retry with jitter for safe/idempotent operations (max 3); circuit breaker after rolling failures; correlation and causation IDs on every request/event; service JWT/mTLS boundary; fallback is an explicit degraded state, never fabricated data. Commands require idempotency keys. Critical matching and payment flows avoid long synchronous chains.
