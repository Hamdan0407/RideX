# Resilience Architecture

Use bounded timeouts, jittered retries only for safe/idempotent operations, circuit breakers, bulkheads per provider, outbox publishing, consumer idempotency, Redis locks with expiry, readiness/liveness checks, graceful shutdown, DLQs, backups, point-in-time restore, and rollback-compatible migrations. Provider outage yields explicit estimate/payment/notification degraded states; Kafka outage buffers outbox; Redis outage falls back to bounded database search; database outage fails closed and preserves commands for retry where safe.
