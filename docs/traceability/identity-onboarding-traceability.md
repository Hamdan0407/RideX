# Identity and Onboarding Traceability

| Requirement | Implementation | Evidence |
|---|---|---|
| FR-001 | `gateway/.../SecurityConfig.java`, `JwtService.java` | auth integration tests |
| FR-002 | `SecurityConfig.java`, passenger role filter | authorization configuration |
| FR-004 | `IdentityService.audit`, `CorrelationIdFilter`, structured logging | audit schema and tests |
| NFR-004 | Argon2id, JWT, DTO validation, Spring Security | Maven verification/security review |
| NFR-005 | minimal user/profile schema, no password response | password non-disclosure test |
| NFR-006 | refresh-token revocation/rotation and idempotent token lookup | integration coverage |
| NFR-007 | health, metrics, correlation ID, Actuator | health/metrics integration test |
| NFR-008 | `/api/v1`, DTOs, Flyway V1 migration | migration validation and build |
| FR-003 | `driver/DriverService.java`, V2/V3 migrations | `/api/v1/drivers/*` | drivers, driver_documents, vehicles | ownership/RBAC tests | onboarding integration |
| FR-025 | `DriverService.audit`, onboarding_audit_events | admin review endpoints | onboarding_audit_events | ADMIN-only mutation | audit persistence |
| FR-026 | driver DTO/service and V2/V3 | document/vehicle APIs | driver_documents, vehicles | metadata validation | migration/integration |
| NFR-004 | validation, role checks, storage-key validation | onboarding endpoints | review tables/outbox | IDOR and redaction tests | security integration |
| NFR-006 | V3 outbox schema and idempotency design | review/event endpoints | onboarding_outbox | duplicate/stale version tests | outbox integration |
| NFR-007 | correlation IDs, audit timestamps | onboarding endpoints | audit/outbox indexes | correlation/health/metrics tests | observability evidence |
| NFR-008 | forward-only V3 migration | onboarding APIs/events | owned driver schema | Flyway validation | migration evidence |
