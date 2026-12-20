# Release 3 implementation status

**Decision: HOLD.** The quality gate in `driver-onboarding-quality-gate.md` is authoritative. Release 4 has not started.

| Area | Implementation | Verification |
|---|---|---|
| Driver and vehicle onboarding | DriverService, DriverStatusService, AdminOnboardingController | Flow, profile update, status, API route, event-envelope, and PostgreSQL approval tests; complete API contract matrix pending |
| Outbox producer | OnboardingOutboxService, OnboardingOutboxPublisher, KafkaOnboardingBroker | PostgreSQL/Kafka acknowledgement, rollback, concurrent claims, expired lease recovery, unreachable-producer retry, real standalone Kafka restart, simulated after-ack crash, and failed state tests; operational replay pending |
| Consumer | OnboardingEventConsumer, OnboardingInbox | Per-event Kafka listener contract, deduplication, restart, poison record and DLQ tests |
| Persistence | Flyway V1–V6 | PostgreSQL migration and real isolated PostgreSQL restart tests |
| Security | JWT filter, role routes, restricted metadata queries, redacted Kafka producer logging | Representative role, IDOR, validation and error tests; exhaustive endpoint contract and log capture pending |

The current test count and exact open conditions are recorded in `driver-onboarding-quality-gate.md`. Do not infer release approval from a passing Maven build alone.
