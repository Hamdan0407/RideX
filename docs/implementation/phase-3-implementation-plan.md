# RideX Phase 3 Implementation Plan

**Status:** Draft for explicit approval  
**Scope:** Planning only; no source code, migrations, infrastructure, or mobile implementation is authorized.

## Principles and workflow

Work is incremental, bounded-context based, contract-first, PR-reviewed, test-first where practical, and database-per-service. APIs/events remain versioned; migrations use expand/contract; risky behavior uses feature flags; secrets stay outside source control. Every item follows: requirement → approved contract → implementation → tests → security/performance checks → review → evidence → gate.

## Implementation phases and gates

Each phase has the common gate: build/format/static analysis, unit and relevant integration/contract/security tests, observability, documentation, acceptance evidence, PR review, rollback note, and traceability update. The following phase-specific plan defines objective/scope/services/mobile/API-events/data/dependencies/risks/tests/security/observability/acceptance/exit/rollback/docs.

| Phase | Objective and scope | Services/mobile/API-events/data | Dependencies and risks | Acceptance / exit / rollback |
|---|---|---|---|---|
| 3.0 Foundation | repositories, branching, standards, templates | all; no business mobile; health/error conventions | tooling choice | checks run; revert template PR |
| 3.1 Local environment | reproducible developer dependencies | gateway candidates, DB/Redis/Kafka; no prod data | machine variance | clean setup and smoke; remove local config |
| 3.2 Platform foundation | logging, auth plumbing, outbox, correlation | gateway/audit; health endpoints/events | secret leakage | security baseline; disable feature flag |
| 3.3 Identity/access | registration/login/refresh/RBAC | Identity, Passenger; auth APIs/events; identity schema | takeover | auth/security/contract tests; revoke release |
| 3.4 Onboarding | passenger/driver profiles/doc metadata | Passenger, Driver; onboarding APIs/events; profile schema | PII/upload abuse | ownership and upload tests; disable onboarding |
| 3.5 Vehicle/verification | vehicle and manual review | Driver+Vehicle, Admin; verification events; driver schema | fake docs | audit evidence; revert approval UI |
| 3.6 Pricing | estimates and fare versions | Pricing; estimate API; no financial capture | provider/rounding | formula tests; restore prior config |
| 3.7 Ride lifecycle | request/state/cancel/history | Ride; ride APIs/events; ride schema | invalid transitions | state contract/e2e; flag ride creation |
| 3.8 Availability/location | online state and positions | Location/Driver; location API/events; PostGIS/Redis derived index | stale/spoofed location | freshness tests; disable live lookup |
| 3.9 Matching | eligibility/offers/locks | Matching/Ride; offer events; offer data | duplicate assignment | concurrency/load evidence; stop matcher |
| 3.10 Tracking | authenticated WebSocket/STOMP | Location/Ride; location updates; no new authority | fanout | reconnect/latency tests; fallback polling/status |
| 3.11 Completion | actual distance/time and final fare | Ride/Pricing; completion events; fare snapshot | disagreement | final-fare evidence; flag completion |
| 3.12 Payments/ledger | cash/Razorpay boundary/refunds | Payment+Ledger; payment events; finance schema | duplicate callbacks | reconciliation/ledger tests; keep PAYMENT_PENDING |
| 3.13 Notifications | FCM requests/delivery | Notification; notification events; notification schema | provider outage | retry/DLQ evidence; suppress noncritical sends |
| 3.14 Ratings | one-per-party ratings | Rating; rating event; rating schema | abuse | authorization tests; disable ratings |
| 3.15 Operations | support/admin/audit views | Ops/Audit; ops APIs/events; case/audit schema | privilege escalation | RBAC/audit evidence; revoke admin feature |
| 3.16 Security hardening | threat controls and dependency scan | all; no new API | regressions | high/critical findings zero; rollback patch |
| 3.17 Observability | dashboards, alerts, traces | all; metric/event conventions | PII in logs | alert drill evidence; revert dashboards |
| 3.18 E2E integration | complete passenger/driver journeys | all; contract suite; test fixtures | flaky tests | regression green; stop promotion |
| 3.19 Performance/resilience | load, stress, spike, soak, failure | matching/location/payment; no schema change | capacity gaps | approved targets/recovery; scale or hold |
| 3.20 Release readiness | UAT, deployment/rollback/runbooks | all; release evidence | unresolved risks | product/security/SRE sign-off; no release |

## Mobile implementation order

Flutter foundation → theme/design system → navigation → API client → secure token storage → auth screens → passenger profile → driver onboarding → document upload → map/location permission → destination search → fare estimate → ride request → driver offer/dashboard/acceptance → live tracking → completion → payment → ratings → notifications → support → loading/error/empty/offline states. Each screen requires backend/API dependencies, state-management tests, permissions review, widget/integration tests, and acceptance evidence before merge. Local storage is limited to tokens, safe preferences, and resumable UI state; location/document data is not casually cached.

## Contract-first process

Confirm approved `/api/v1` or event v1 contract; add schema validation; write provider/consumer tests; implement producer/provider then consumer; add timeout/retry/idempotency; add logs/metrics/traces; run integration/security tests; update traceability; review and merge. Breaking changes require a new version, compatibility window, migration plan, and architecture review.

## Quality-gate policy

PR: build, format, static analysis, unit, contract, secret/dependency scan. Service: repository/controller/integration/security/observability evidence. Feature: acceptance, regression, performance risk, rollback. Sprint: demo, all stories gated, no critical/high defects. Release/environment: integration, E2E, security, performance, UAT, health/smoke, approval. Production readiness additionally requires backup/restore, rollback drill, runbooks, dashboards, alerts, and owner sign-off.
