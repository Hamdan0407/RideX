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

Requirements are mapped to their approved design and to implementation evidence as each release is completed. Future release rows remain design mappings.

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

## Release 4 implementation evidence

| Requirement | Implementation | API/event contract | Migration | Direct tests |
|---|---|---|---|---|
| FR-010, FR-011 | `RideController`, `RideService`, `PricingService`, `RouteEstimator` | API-RIDE-001, API-FARE-001; RideRequested | V9 rides, fare_estimates, pricing_rules | Release4RideFlowTests, Release4PricingAndContractTests, Release4PostgresKafkaTests |
| FR-013, FR-014 | `RideStateMachine`, versioned ride updates, `RideCommandExecutor` | API-RIDE-003; RideCancelled | V9 rides.version, ride_command_idempotency | Release4RideFlowTests, Release4PricingAndContractTests, Release4PostgresKafkaTests |
| FR-016 | `RideService.cancel` | API-RIDE-003; RideCancelled | V9 cancellation fields and audit | Release4RideFlowTests, Release4PostgresKafkaTests |
| FR-027 | `PricingConfiguration`, `PricingService`; integer paise and HALF_UP rounding | API-FARE-001; no final-fare command in Release 4 | V9 pricing_rules, pricing_rule_activations, fare_estimates | Release4PricingAndContractTests |
| FR-025, NFR-004, NFR-005 | SecurityConfig, ownership checks, strict ride DTOs, ride audit | `/api/v1/rides` and RideRequested/RideCancelled | V9 ride_audit_events | Release4RideFlowTests, Release4PricingAndContractTests |
| NFR-006, NFR-007 | Ride outbox, Kafka broker, signed consumer, receipt inbox, correlation, metrics | `ridex.ride.v1` envelope and DLQ | V9 ride_outbox, ride_event_inbox, ride_event_receipts | Release4OutboxReliabilityTests, Release4PostgresKafkaTests |
| NFR-008 | versioned API/event and logical Pricing/Ride ownership | ADR-006, API/event contract addendum | Flyway V9–V10 | Release4PostgresKafkaTests, PostgresMigrationTests |

This Release 4 mapping covers only the Ride and Pricing parts of the broad FR ranges. Matching, trip progress, final fare, payment and other future parts remain assigned to later releases. The Release 4 quality-gate report is authoritative for actual test results and decision.
## Release 5 implementation traceability

| Requirement | Implementation / contract | Migration | Direct verification |
|---|---|---|---|
| FR-012 matching and expiring offers | `MatchingService`, `MatchingController`; Release 5 API/event addenda | V11 | `Release5MatchingFlowTests` (full flow, rejection, expiry), `Release5PostgisRedisTests` (concurrent assignment, worker reservation, local load) |
| FR-013/FR-014 ride transitions and duplicate commands | `RideStateMachine`, `TripService`, `RideService`, `RideCommandExecutor`; state-machine document | V11 | `Release5MatchingFlowTests`, `Release5ApiRideFlowTests` (HTTP lifecycle), `Release5ApiSecurityTests` (persisted key/version), `Release5PostgisRedisTests` (assignment race) |
| FR-015 location and real-time status | `DriverPresenceService`, `PresenceRecoveryJob`, `TrackingSocketConfig`, `RealtimePublisher`; Release 5 design | V11–V13 | `Release5DriverPresenceTests`, `Release5PostgisRedisTests` (PostGIS, Redis recovery, load), `Release5WebSocketTests` |
| FR-016 cancellation and audit | `RideService`, `TripService`, Ride outbox; Release 5 API/event addenda | V9, V11 | `Release5MatchingFlowTests` (configured post-acceptance fee, driver reason, assignment release), `Release4RideFlowTests` |
| FR-027 final fare | `PricingService.finalFare`, `TripService`, `DriverPresenceService`; state-machine document | V11, V13 | `Release5MatchingFlowTests` (actual distance/duration and positive final fare); route-provider and distance accuracy validation remain pre-launch |
| NFR-004/NFR-005 security/privacy | Driver-role controllers, ride ownership checks, restricted tracking topic; Release 5 design | V11–V12 | `Release5ApiSecurityTests`, `Release5DriverPresenceTests`, `Release5WebSocketTests`, `OnboardingSecurityTests` |
| NFR-006/NFR-007 reliability/observability | Signed Ride/Driver transactional outbox, inbox and Kafka publisher; `RealtimePublisher`; health/metrics | V9, V11–V13 | `Release5EventContractTests`, `Release5KafkaDeliveryTests`, `Release5PostgisRedisTests` (recovery), `Release4OutboxReliabilityTests`, `Release5ApiSecurityTests` (health/metrics) |

The Release 5 quality-gate report records the final test counts and decision. This matrix maps implementation and intended direct verification; it is not itself approval.

## Release 6 implementation traceability

| Requirement | Implementation and contract | Migration | Verification |
|---|---|---|---|
| FR-020 payment authorization/capture | `PaymentService`, `PaymentController`, `RazorpayOrders`; Release 6 API/event addenda | V14 finance payments, ledger, outbox | `Release6FinanceRatingTests`, `Release6ApiSecurityTests`, `Release6PostgresKafkaTests` |
| FR-021 callback idempotency, retry and audit | Raw-body HMAC, provider event-ID inbox, payment locks, stable attempt receipts, `finance_audit`; API-PAY-002 and retry addendum | V14 webhook inbox and audit; V16 payment attempts and reconciliation alerts | `Release6FinanceRatingTests`, `Release6ApiSecurityTests`, `Release6ReliabilityTests` |
| FR-022 ride/payment notifications | `NotificationService`, encrypted `DeviceTokens`, FCM adapter, retry job; API-NOTIF-001 | V14 notifications, devices, inbox; V17 device audit | `Release6NotificationTests`, `Release6ReliabilityTests` |
| FR-023 one rating per party | `RatingService`, owner and completed-ride checks; API-RATE-001, RatingSubmitted | V14 `ride_ratings` unique ride/role | `Release6FinanceRatingTests`, `Release6ApiSecurityTests` |
| FR-028 configurable commission | `CommissionConfiguration` ADMIN/version/audit; `PaymentService` snapshots category basis points and calculates ledger split | V14 rules; V18 commission audit and payment snapshot | `Release6FinanceRatingTests`, `Release6ApiSecurityTests` |
| FR-029 refunds, cash/online ledger and payout records | `PaymentService`, `RazorpayRefundJob`, refund callback, cash settlement and payout references; API-PAY-003 and Release 6 addendum | V14 refunds and balanced ledger; V15 payout settlement | `Release6FinanceRatingTests`, `Release6ReliabilityTests` |
| NFR-004/NFR-005 security/privacy | Role/owner checks, webhook signature, token encryption, restricted responses, notification rate limits | V14 finance and notification ownership data; V19 rate limits | `Release6ApiSecurityTests`, `Release6NotificationTests` |
| NFR-006/NFR-007 reliability/observability | `Release6Events` transactional outbox, acknowledgement, inbox, retry/FAILED and metrics | V14 outbox and inbox | `Release6PostgresKafkaTests`, `Release6ReliabilityTests`, `Release6EventContractTests` |

The Release 6 quality-gate report is authoritative for actual results. This matrix does not itself declare approval or provider readiness.

## Release 7 operations traceability

| Requirement | Implementation and contract | Migration | Verification |
|---|---|---|---|
| API-SUPPORT-001; support cases and notes | `OperationsController`, `OperationsService`, `OperationsModels`; Release 7 API addendum | V20 support_cases, support_case_notes | `Release7OperationsTests` |
| API-ADMIN-002; ride list and timeline | Operations read APIs with staff authorization and audit records | V20 ops_audit_logs | `Release7OperationsTests` |
| NFR-004/NFR-005; RBAC, ownership, privacy | SecurityConfig role routing, ride ownership checks, internal-note filtering | V20 ownership and audit columns | `Release7OperationsTests` |
