# Release 4 — Pricing and Ride Core quality gate

**Status: PASSED**
**Phase completion: 100%**
**Quality gate: Passed**
**Recommendation: Release 4 is complete; Release 5 requires separate authorization**

## Final validation

On 20 December 2026, the manual-review remediation was validated with `mvn -B verify` in `gateway/`: **81 tests, 0 failures, 0 errors, 0 skipped**, and `BUILD SUCCESS` (exit code 0). The run used PostgreSQL 18 at `jdbc:postgresql://localhost:5432/ridex_release3_test`, an isolated PostgreSQL 18 restart cluster at port 5543, embedded Kafka for delivery/consumer/DLQ tests, and standalone Kafka 3.8.1 at port 19092 for a real broker restart. `RIDEX_TEST_POSTGRES_URL`, `RIDEX_RESTART_PG_CTL`, `RIDEX_RESTART_PG_DATA`, and `RIDEX_STANDALONE_KAFKA_PID` enabled the external dependency tests. The Maven log is `gateway/target/pr2-manual-premerge-verify.log` locally; the tracked test summary is [release4-verify-evidence.txt](release4-verify-evidence.txt). Flyway validated and applied V1–V10 on PostgreSQL and on a clean H2 test database. No tests were skipped and no `-DskipTests` option was used. Maven has no configured static analysis plugin.

| Gate area | Direct evidence |
|---|---|
| Pricing, rounding, version/activation audit, surge, capped discount, invalid routes/categories | `Release4PricingAndContractTests`: 5 passed; `Release4RideFlowTests`: 4 passed |
| Estimate API, ride creation/history/timeline, ownership, role checks, IDOR, cancellation, idempotency, version conflicts, rate limit and error/correlation format | `Release4RideFlowTests`: 4 passed; `Release4PostgresKafkaTests`: 7 passed |
| Transactional rollback, post-commit Kafka acknowledgement, concurrent claims, concurrent cancellation, duplicate receipt prevention, retry, FAILED state, expired claim recovery and DLQ | `Release4OutboxReliabilityTests`: 4 passed; `Release4PostgresKafkaTests`: 7 passed |
| API and event contract envelope, HMAC signature, topic/partition key, minimal payload, consumer receipt | `Release4PricingAndContractTests`: 5 passed; `Release4PostgresKafkaTests`: 7 passed |
| Migration and logical ownership | `PostgresMigrationTests`: 6 passed; `PostgresRestartTests`: 1 passed; `ServiceBoundaryTests`: 3 passed |
| Existing identity/onboarding, security, health/metrics and standalone Kafka restart regression | The remaining classes in the 81-test run, including `StandaloneKafkaRestartTests`: 2 passed |

## Implemented scope

Versioned INR BIKE/MINI/SEDAN pricing has auditable activation and deterministic fixture tests. Quotes calculate and persist a Pricing-owned estimate with version and expiry; ride creation recalculates and stores an immutable snapshot. Ride creation and passenger cancellation write ride, audit, and outbox data in one transaction. Ownership checks, bounded history and timeline pagination, rate limits, version checks, and persisted idempotency protect the APIs. RideRequested and RideCancelled use signed v1 envelopes, broker acknowledgement, safe claiming, bounded retry/FAILED state, and a persistent inbox for the declared audit consumer. API/event addenda, ADR-006, state diagram, pricing design, database ownership and traceability are updated. No Release 5 implementation was created.

## Release boundary and pre-launch validation

No production category prices were hardcoded; approved launch rates must be configured with the audited activation process. The deterministic Chennai route baseline requires provider-backed route and service-area validation before launch. Provider limits, privacy/legal review, capacity planning, Kafka ACL/TLS, and deployment secret management remain pre-launch items. `RIDEX_RIDE_EVENT_SECRET` is required at runtime and must be at least 32 characters. The estimate API returns 503 without an active category rule. Final fare calculation, matching, trip progress, payment, location, notification, rating and Flutter behavior are outside Release 4. There is no known Critical or High defect in the tested Release 4 scope.

V9–V10 are additive. Roll back application traffic to the prior release without dropping new tables; retain outbox/inbox/audit rows for reconciliation. Separate Pricing and Ride deployments require a later migration and gate. This gate does not authorize Release 5 implementation.

## PR #2 manual merge verification

The [manual review record](pr2-manual-review.md) documents the findings, fixes, source/target branches and merge commit `1b45dafca9e750ada9e389cf750e13259a937938`. After the normal merge into `main`, `mvn -B verify` completed again with **81 tests, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS** using the full PostgreSQL and Kafka restart test setup. This merge verification does not authorize Release 5 implementation.
