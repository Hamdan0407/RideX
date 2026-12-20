# PR #2 manual review — Pricing and Ride Core

**Review date:** 20 December 2026
**Source:** `feat/release-4-pricing-ride-core`
**Target:** `main`
**Review method:** repository documents, architecture decisions, implementation, contracts, tests, Git diff/history and local validation. No external code review service was used for this decision.

## Findings and resolution

| Finding | Resolution |
|---|---|
| The fare breakdown could report a discount larger than the subtotal while clamping the total to zero. | Cap the applied discount at the pre-discount subtotal; add a deterministic surge/discount regression test. Bound configured rule amounts for safe integer arithmetic. |
| An active pricing pointer could reference a rule for another category if written outside the configuration service. | Require rule and active-pointer categories to match when selecting an estimate; retain auditable activation through `PricingConfiguration`. |
| Headline API/event catalog rows described future routes, roles, payloads and consumers while the Release 4 addenda described the implementation. | Align the active catalog rows with Release 4, and identify future service routes and subscriptions separately. |
| Release 4 documentation and the PR description requested an external bot; Release 3 evidence inaccurately named the local `main` branch. | Remove the bot request from project documentation and PR metadata; correct the historical branch reference. |

All listed findings were corrected before merge. Pricing regression tests and the full suite were rerun after the code changes.

## Review checklist

| Check | Evidence and decision |
|---|---|
| Release 3 gate | PASSED at commit `4725e36`: 60 tests, 0 failures/errors/skipped, recorded in `driver-onboarding-quality-gate.md` and `release3-verify-evidence.txt`. The Release 3 commit is an ancestor of PR #2. |
| Release 4 gate | PASSED after remediation: 81 tests, 0 failures/errors/skipped. `release4-pricing-ride-core-quality-gate.md` and `release4-verify-evidence.txt`. |
| Release 5 scope | Diff contains Pricing/Ride core, their tests, migrations and documents. No matching, assignment, trip completion, payment, live location, notification, rating or Flutter implementation. The internal system state policy does not start matching. |
| Merge conflicts | `git merge-tree` reported no conflict markers against `origin/main`; GitHub reported PR #2 mergeable with source and target above. |
| Secrets | Reviewed the PR diff and scanned for private-key blocks and literal credential assignments. Runtime database, JWT and event secrets are environment placeholders. The only literal signing/JWT values are clearly test-only fixtures in test resources. No production secret was found. |
| API/event contracts | Active catalog and detailed addenda match the versioned ride endpoints, request/response DTOs, role limits, signed `RideRequested` and `RideCancelled` envelopes, audit consumer and deferred subscribers. |
| Security and reliability tests | `Release4RideFlowTests`, `Release4PricingAndContractTests`, `Release4OutboxReliabilityTests`, `Release4PostgresKafkaTests`, `PostgresMigrationTests`, `PostgresRestartTests`, `ServiceBoundaryTests` and existing identity/onboarding security/contract suites cover ownership, IDOR, roles, invalid/missing JWT, idempotency, version conflicts, rollback, broker acknowledgement, concurrent claiming, retry, FAILED state, inbox deduplication, DLQ, Flyway and restart behavior. |
| Docker configuration | No Dockerfile, Compose file, or `.dockerignore` exists in this repository. Container architecture is a design document; no Docker runtime configuration was changed by PR #2. |
| Launch pricing and routing | No production rates are seeded. Approved Bike/Mini/Sedan rates are pending configuration; test fixtures supply rates. Provider-backed route and service-area validation are documented as pre-launch work. |
| Traceability and docs | API/event catalogs, database ownership, ADR-006, ride state machine, pricing design, implementation status, quality-gate report and requirements traceability are updated. |

## Pre-merge validation

`mvn -B verify` in `gateway/` completed with **BUILD SUCCESS: 81 tests, 0 failures, 0 errors, 0 skipped**. This run enabled real PostgreSQL, the isolated PostgreSQL restart cluster, embedded Kafka, and standalone Kafka restart tests. No `-DskipTests` option was used. Raw local log: `gateway/target/pr2-manual-premerge-verify.log`.

## Merge decision

**Merged by normal merge into `main`** after the `foundation` workflow completed successfully and GitHub reported the PR mergeable. The GitHub merge commit is `1b45dafca9e750ada9e389cf750e13259a937938`, with parents `a79777d2010011add726d1a6fa1a5516071163cd` (`main` before merge) and `2a86b46c9d2a9cb42f800c3106246af4948133b0` (reviewed feature head). PR #2 is merged.

## Post-merge verification

Local `main` was fast-forwarded to the GitHub merge commit. `mvn -B verify` ran again in `gateway/` with real PostgreSQL, embedded Kafka, isolated PostgreSQL restart, and standalone Kafka restart enabled. **BUILD SUCCESS: 81 tests, 0 failures, 0 errors, 0 skipped**, exit code 0. No `-DskipTests` option was used. Raw local log: `gateway/target/pr2-manual-postmerge-verify.log`. No Release 5 work was started.
