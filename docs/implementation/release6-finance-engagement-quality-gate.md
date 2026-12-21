# Release 6 finance and engagement quality gate

## Scope and baseline

Release 6 was branched from merged Release 5 `main` commit `471194c9515cf10f22fcaa9189fe21ba9dddfacd`. The roadmap scope is cash and Razorpay payments, auditable ledger and reconciliation, ratings, and notifications. No Flutter or Release 7/8 work is included.

## Implementation

- `gateway/src/main/java/com/ridex/gateway/engagement/`: payment and refund commands, provider order/refund workers, signed webhook inbox, payment attempts and late capture alerts, commission configuration and snapshots, balanced ledger and payout settlement, ratings, notification fanout and FCM delivery, encrypted device tokens, rate limiting, signed Kafka outbox publisher and deduplicating consumer.
- `gateway/src/main/java/com/ridex/gateway/identity/SecurityConfig.java` and `common/GlobalExceptionHandler.java`: route authorization and error mapping.
- `gateway/src/main/resources/db/migration/V14`–`V19`: finance, rating, notification, audit, retry, payment attempt, commission snapshot, and rate-limit tables/columns. Migrations are additive.
- `docs/api/contracts/mvp-api-contracts.md`, `docs/events/contracts/mvp-event-contracts.md`, `docs/architecture/release6-finance-engagement.md`, `docs/traceability/requirements-traceability-matrix.md`, and `docs/implementation/release6-local-development.md`: API, event, architecture, traceability and operations contracts.

## Verification and decision

**Quality gate: PASSED. Phase completion: 100% for the approved Release 6 scope.** The final command was `mvn -B verify` from `gateway/` with Java 21 and the local PostgreSQL/PostGIS, Redis, and Kafka dependencies. The run completed on 2026-12-21 at 23:37:34 +05:30 in 11:03 with **BUILD SUCCESS; 118 tests, 0 failures, 0 errors, 3 skipped**. Evidence is in the Maven Surefire reports and the local ignored `gateway/target/release6-verify-final.log`.

The three skipped tests are the pre-existing `PostgresRestartTests` (1) and `StandaloneKafkaRestartTests` (2), which require the optional `RIDEX_RESTART_PG_CTL` and standalone broker restart harness. Release 6's real PostgreSQL/Kafka tests were enabled and passed. `Release6PostgresKafkaTests` (2) verifies Flyway V14, outbox rollback, concurrent claims, broker acknowledgement, lease recovery, inbox deduplication, and financial concurrency. `Release6ReliabilityTests` (3) verifies bounded outbox, order, and notification retries. `Release6FinanceRatingTests` (5), `Release6ApiSecurityTests` (3), `Release6NotificationTests` (1), and `Release6EventContractTests` (1) cover finance/rating rules, authorization, notification privacy, signed event envelopes, tamper rejection, and duplicate delivery. Earlier release regression tests also passed. No static-analysis plugin is configured in Maven. `git diff --check` and a source/document scan for common private-key, live-payment-key, and cloud-key signatures found no issue.

Recommendation: open a Release 6 PR targeting `main` for review. Do not merge the PR or start Release 7.

## Known limitations and pre-launch validation

- Real Razorpay and FCM sandbox accounts/credentials are not stored in the repository; test provider fixtures and real local infrastructure cover commands and recovery. Provider sandbox validation, credential rotation, Kafka ACL/TLS, and callback registration remain pre-launch checks.
- Approved Chennai launch fare and commission rates must be configured; test rates are fixtures only. Route accuracy, legal/privacy review, capacity, and provider limits remain pre-launch checks.
- Late capture on a superseded payment attempt is held for manual reconciliation before payout settlement. FCM `SENT` means provider acceptance, not confirmed display on a phone.
- Rollback retains financial and outbox data for reconciliation; it does not delete or replay ledger entries.
