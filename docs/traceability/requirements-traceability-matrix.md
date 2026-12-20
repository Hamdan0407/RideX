# Requirements Traceability Matrix

| Requirement | Epic/feature | Domain/service | Contract/design | Security/test evidence |
|---|---|---|---|---|
| FR-001–004 | E1 Identity | Identity/Passenger | auth catalog, ADR-003 | RBAC, API/security |
| FR-010–016 | E3/E4/E5 Ride | Ride/Matching/Location | ride state, REST/events, ADR-002 | state/API/integration/load |
| FR-020–022 | E6 Finance/E7 | Payment/Notification | payment/event catalog | callback/security/contract |
| FR-023–025 | E7/E8 | Rating/Ops/Audit | API/event catalog | RBAC/audit/API |
| FR-026 | E2 Driver supply | Driver/Vehicle/Ops | onboarding API/events | upload/security/integration |
| FR-027–029 | E3/E6 Finance | Pricing/Payment/Ledger | pricing/finance design | ledger/reconciliation/security |
| FR-030 | E8 Operations | Ops/Audit | retention/security docs | privacy/security/UAT |
| NFR-001–003 | all P0 | all critical services | resilience/capacity docs | load/failure/availability |
| NFR-004–005 | all P0 | Gateway/Identity/Audit | security/threat model | security/privacy tests |
| NFR-006–008 | all P0 | platform services | communication/ADR docs | contract/integration/observability |
| NFR-009 | mobile journeys | Flutter design scope | product/user stories | widget/accessibility |
| NFR-010 | E4/E5 | Matching/Location/Ride | capacity model | load/stress/soak |

All requirements map to Phase 2 artifacts; Phase 3 implementation references remain intentionally unassigned until approval.

## Release 3 implementation evidence

| Requirement | Implementation | Endpoint / event | Data | Test evidence |
|---|---|---|---|---|
| FR-003, FR-026 | DriverService, DriverStatusService, AdminOnboardingController, OnboardingCommandIdempotency | `/api/v1/drivers/*`, `/api/v1/admin/*`; nine required onboarding events plus DriverProfileUpdated and DriverDocumentDeleted | drivers, vehicles, driver_documents, onboarding_audit_events, onboarding_command_idempotency, onboarding_api_rate_limits; Flyway V2–V5, V7–V8 | DriverOnboardingFlowTests (flow, profile update, API reads and event envelopes), DriverStatusRulesTests, Release3ApiContractTests (idempotency, client versions, pagination, rate limit, document deletion); direct endpoint flow assertions and shared role/error matrix |
| FR-004, FR-025 | audit writes, correlation filter, signed event envelope | review/deletion/replay endpoints; onboarding events | onboarding_audit_events | DriverOnboardingFlowTests, Release3ApiContractTests, OnboardingOutboxTests, Release3EventConsumerContractTests |
| NFR-004, NFR-005 | SecurityConfig, JwtAuthenticationFilter, document metadata validation, signed Kafka envelopes | protected onboarding APIs | private metadata only | OnboardingSecurityTests, Release3ApiContractTests (role matrix, deletion IDOR, secret-safe errors), DriverOnboardingFlowTests, Release3EventConsumerContractTests (unsigned and tampered event denial); deployment ACL/encryption validation remains pre-launch |
| NFR-006 | OnboardingOutboxService, OnboardingOutboxPublisher, OnboardingInbox, OnboardingEventConsumer | v1 onboarding events, `ridex.driver.v1` and DLQ; declared `driver-audit-projection` consumer | onboarding_outbox, onboarding_inbox, onboarding_event_receipts; Flyway V3–V4, V6 | OnboardingOutboxTests, PostgresMigrationTests, KafkaDeliveryTests, PostgresKafkaDeliveryTests, Release3EventConsumerContractTests, StandaloneKafkaRestartTests; broker and database restart tests with isolated processes |
| NFR-007 | correlation filter, metrics counters, health | `X-Correlation-Id`, `/internal/health` | audit correlation | GatewayApplicationTests, IdentityIntegrationTests |
| NFR-008 | Flyway V2–V8; ADR-005 | versioned APIs/events | driver-owned tables, outbox, consumer receipts, command idempotency, API rate limits | PostgresMigrationTests and PostgresRestartTests on PostgreSQL 18; ServiceBoundaryTests enforce source/migration ownership in the temporary modular monolith |

The authoritative Release 3 decision and exact final validation result are in `docs/implementation/driver-onboarding-quality-gate.md`. This matrix maps the Release 3 implementation and test classes; Phase 2 design entries for later releases remain future scope.
