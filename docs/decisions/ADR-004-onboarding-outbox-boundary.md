# ADR-004 Onboarding Outbox Boundary

**Status:** Implemented for the Release 3 producer and Driver-owned audit receipt consumer; release approval remains subject to the quality gate.  
**Decision:** Persist Release 3 event envelopes in the driver-owned `onboarding_outbox` table in the same transaction as the domain mutation. The post-commit publisher claims pending rows, publishes by event ID, retries bounded failures, and marks terminal failures `FAILED`.  
**Context:** Direct publication from controllers would lose events or create duplicate side effects around transaction boundaries.  
**Consequence:** Reliable intent persistence and replayability. Broker acknowledgement, claim locking, and consumer deduplication are implemented; operational replay and exact crash-boundary proof remain quality-gate conditions.  
**Traceability:** FR-003, FR-004, FR-025, FR-026, NFR-006, NFR-007, NFR-008.

The current implementation uses Spring Kafka's acknowledged send, a scheduled poller, database row claims, five bounded attempts, and a persistent inbox. The application Kafka listener records receipts transactionally and routes poison messages to a Kafka dead-letter topic. Tests exercise real PostgreSQL and embedded Kafka as well as deterministic failure paths. Release approval is determined by the final quality-gate report, including API/event contract and producer failure evidence.

Database migrations V4–V6 add persistent claim/retry/inbox state, the manual driver approval flag, and consumer receipts. The publisher marks `PUBLISHED` only after the Kafka send future completes. A permanent failure or exhausted retry marks `FAILED`. PostgreSQL/Kafka acknowledgement, PostgreSQL concurrency, consumer dead-letter behavior, an isolated PostgreSQL process restart, and a standalone Kafka process restart have direct integration tests. An ADMIN-only, audited replay command requeues terminal failed events while retaining their event ID. Simulated after-acknowledgement crash and real broker/database process restart are covered; every OS-level publisher crash instant is not exhaustively testable.
