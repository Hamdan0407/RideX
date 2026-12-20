# ADR-002 Integration and Reliability Patterns

**Status:** Proposed  
**Decision:** REST for commands/queries, Kafka v1 events for durable integration, WebSocket/STOMP for active-trip delivery, outbox plus idempotent consumers, Redis GEO for derived matching lookup, PostGIS as authoritative geographic store.  
**Alternatives:** synchronous chains, direct database sharing, polling-only tracking.  
**Consequences:** resilient flows and scalable reads; operational lag and replay complexity.  
**Traceability:** FR-012/014/015/021, NFR-001/002/006/007/010.
