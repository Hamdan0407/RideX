# ADR-001 Platform and Service Boundaries

**Status:** Proposed  
**Decision:** Flutter mobile-only, Spring Boot services, logical database-per-service, and MVP consolidation of Driver+Vehicle and Payment+Ledger.  
**Context:** Chennai MVP needs independent ride/matching scaling and ownership without excessive operational overhead.  
**Alternatives:** modular monolith, shared database, separate service per feature.  
**Consequences:** clear ownership and failure isolation; higher operational complexity and eventual consistency.  
**Risks:** boundary changes as telemetry arrives.  
**Traceability:** FR-002/003/013/029, NFR-003/006/008.
