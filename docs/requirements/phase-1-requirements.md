# RideX — Phase 1 Requirements Analysis

**Status:** Approved with documented assumptions  
**Phase:** 1 — Requirement Analysis  
**Baseline:** Empty repository at analysis time

## 1. Product intent

RideX is a ride-hailing platform connecting passengers with drivers, supporting trip discovery, matching, live trip progress, payments, notifications, and operational support. The system must support safe, auditable, and reliable transport operations.

## 2. Actors and primary use cases

| Actor | Core use cases |
|---|---|
| Passenger | Register/sign in, manage profile, set pickup and destination, view fare estimate, request/cancel ride, track driver and trip, pay, rate, view history, contact support |
| Driver | Register/sign in, submit verification documents, go online/offline, receive/accept/decline offers, navigate to pickup, start/complete/cancel trip, view earnings, rate passenger, contact support |
| Admin/Operations | Manage users and drivers, review verification, monitor active rides, intervene in trips, manage pricing/configuration, review payments/refunds, audit activity, handle disputes |
| Support agent | Search users/rides, view timelines, communicate with parties, create/update cases, issue approved refunds or escalations |
| External providers | Identity/payment provider, maps/geocoding/routing, push/SMS/email delivery |

## 3. Functional requirements

### Identity and access

- **FR-001:** Users shall authenticate securely and receive role-appropriate access.
- **FR-002:** The platform shall support passenger, driver, admin, and support roles with server-side authorization.
- **FR-003:** Driver onboarding shall capture required profile and verification information, with review status and audit history.
- **FR-004:** Sensitive account and session actions shall be logged without exposing secrets or payment data.

### Ride lifecycle

- **FR-010:** A passenger shall request an on-demand ride with pickup, destination, service type, and required preferences.
- **FR-011:** The platform shall return a fare/time estimate with clear INR currency and estimate semantics.
- **FR-012:** The system shall match an eligible nearby driver and present an offer with an expiry.
- **FR-013:** The ride shall have an explicit state machine covering requested, matching, accepted, driver-arriving, passenger-onboard, completed, cancelled, and failed states.
- **FR-014:** Only valid state transitions shall be accepted; duplicate commands/events shall be safely handled.
- **FR-015:** Passenger and driver shall see current ride status and relevant location updates in near real time.
- **FR-016:** Cancellation shall record actor, reason, timestamp, and any applicable fee; cancellation fees apply after driver acceptance.

### Payment, communication, and support

- **FR-020:** The platform shall authorize/capture payment through a provider abstraction and record payment status transitions.
- **FR-021:** Payment retries and provider callbacks shall be idempotent and auditable.
- **FR-022:** The platform shall send ride and payment notifications through configured channels and expose delivery status where available.
- **FR-023:** Passenger and driver shall be able to rate completed rides subject to one-rating-per-party rules.
- **FR-024:** Support shall be able to inspect an immutable ride timeline and record case actions.
- **FR-025:** Admin actions affecting users, rides, pricing, or money shall require authorization and an audit record.
- **FR-026:** Driver verification shall require a driving licence, government identity document, vehicle registration certificate, insurance document, pollution certificate, and profile photograph; manual approval/rejection, updates, and suspensions shall create immutable audit records.
- **FR-027:** The configurable fare shall be `base_fare + distance_fare + time_fare + booking_fee + applicable_tax + surge_amount + waiting_fee - discount`; final fare shall use actual trip distance and duration.
- **FR-028:** Platform commission shall be configurable by vehicle category.
- **FR-029:** Refunds shall require authorized admin/support action. Cash and online payments, refunds, commissions, and payouts shall be recorded in an auditable ledger.
- **FR-030:** The platform shall support data export and account deletion requests, with secure deletion/anonymization subject to retention obligations.

## 4. Non-functional requirements

- **NFR-001 Availability:** Ride-request and active-trip critical paths target 99.9% monthly availability after production baseline measurement.
- **NFR-002 Performance:** API p95 targets: read operations ≤500 ms, ride request ≤1,000 ms excluding third-party latency; active-trip updates should reach clients within 2 seconds under normal load.
- **NFR-003 Scalability:** Services shall scale horizontally and avoid shared mutable state; matching and active-trip workloads shall be independently scalable.
- **NFR-004 Security:** Apply least privilege, TLS in transit, encryption for sensitive data at rest, input validation, rate limits, secret isolation, dependency scanning, and OWASP-aligned testing.
- **NFR-005 Privacy:** Collect only necessary personal/location data, define retention/deletion policies, and restrict access to trip and identity data.
- **NFR-006 Reliability:** Commands/events shall support idempotency, timeouts, bounded retries, dead-letter handling, and observable failure states.
- **NFR-007 Observability:** Structured logs, metrics, traces, correlation IDs, health checks, and actionable alerts are required for production-critical paths.
- **NFR-008 Maintainability:** APIs/events are versioned; business rules are testable outside controllers; migrations are repeatable and backward-compatible.
- **NFR-009 Accessibility:** Mobile experiences should meet WCAG 2.2 AA principles for contrast, labels, focus/order, and error messaging where applicable.
- **NFR-010 Capacity baseline:** The first production baseline shall support 100 concurrent active rides and 500 ride requests/minute under load testing; matching and active-trip workloads shall scale horizontally.

## 5. Acceptance criteria for Phase 1

- All passenger, driver, admin, and support actors and their core journeys are identified.
- MVP inclusions and exclusions are explicit.
- Pricing, cancellation, payment, verification, and privacy rules are testable.
- Provider responsibilities and measurable performance targets are documented.
- Stable requirement identifiers, assumptions, dependencies, and risks are recorded.

## 6. Assumptions and dependencies

- Initial launch market: Chennai, India.
- Currency: INR.
- Initial language: English.
- Initial vehicle categories: Bike, Mini, and Sedan.
- Initial jurisdiction: India.
- MVP is limited to on-demand rides and excludes scheduled rides, multi-stop rides, tips, subscriptions, corporate accounts, ride pooling, promotions/loyalty programs, international markets, and automated identity verification.
- Google Maps Platform provides maps, geocoding, distance, routing, and ETA; Razorpay provides online payments; Firebase Cloud Messaging provides push notifications. SMS/OTP remains a provider abstraction for post-MVP implementation.
- Provider contracts, exact legal/privacy review, and production capacity targets must be revalidated before launch. Performance targets are initial targets and must be revised using production telemetry.
- PostgreSQL, Redis, Kafka, Java/Spring Boot, and Flutter remain platform candidates for subsequent design; no implementation is approved by this document.

## 7. Risks

| ID | Risk | Impact | Mitigation / future validation |
|---|---|---|---|
| R-001 | Regulatory and privacy obligations may require additional India-specific controls | High | Complete legal/privacy review before launch |
| R-002 | Maps, payment, or messaging provider outages may affect trips and revenue | High | Use abstractions, timeouts, retries, circuit breakers, reconciliation, and runbooks |
| R-003 | Location accuracy and driver supply may undermine matching | High | Validate matching policy, telemetry, manual intervention, and pilot thresholds |
| R-004 | Payment disputes, refunds, and cash reconciliation create financial exposure | High | Validate ledger ownership, reconciliation, and approval controls |
| R-005 | Real-time workloads may exceed initial capacity assumptions | Medium | Execute load, stress, spike, and soak testing against the stated baseline |
| R-006 | Retention and deletion obligations may conflict with legal/financial holds | Medium | Validate retention schedule and deletion/anonymization workflow with counsel |

## 8. Resolved approval decisions

All seven Phase 1 approval blockers are resolved:

1. **Launch market and currency:** Chennai, India; INR; English; India jurisdiction; Bike, Mini, and Sedan.
2. **MVP scope:** On-demand passenger/driver mobile experiences, registration, verification, pickup/destination, fare estimation, matching, ride lifecycle, live tracking, cash/online payments, history, ratings/reviews, push notifications, admin operations, and support timeline inspection. Exclusions are recorded in Section 6.
3. **Driver verification policy:** Drivers submit licence, government identity document, vehicle registration, insurance, pollution certificate, and photograph. Admins manually approve/reject; all decisions, updates, and suspensions are immutably audited.
4. **Pricing and finance rules:** Configurable fare formula, actual-distance/duration final fare, post-acceptance cancellation fee, category-based commission, authorized refunds, cash/online payments, and auditable payment/refund/commission/payout ledger.
5. **External providers:** Google Maps Platform, Razorpay, Firebase Cloud Messaging, and an SMS/OTP abstraction, with resilience, observability, and reconciliation requirements.
6. **Performance targets:** 100 concurrent active rides, 500 ride requests/minute, ride-request p95 below 1,000 ms excluding providers, read p95 below 500 ms, active-trip updates within 2 seconds, horizontal scaling, and 99.9% initial availability target.
7. **Data retention and privacy:** Ride, payment/refund/commission/ledger, security/audit, and driver verification records for 7 years or as legally required; detailed location 90 days; notifications 1 year; support cases 3 years; deleted profile data within 30 days unless retention is required. Export, deletion, access restriction, purpose limitation, auditing, secure deletion/anonymization, and applicable Indian incident notification are required.

## 9. Phase 1 quality-gate report

- **Work completed:** Requirements analysis, actor journeys, MVP boundaries, stable FR/NFR identifiers, pricing and finance rules, provider responsibilities, measurable performance targets, privacy/retention policy, assumptions, dependencies, and risks.
- **Files/services changed:** Cleaned and normalized this requirements document only. No services exist or were changed.
- **Tests created/executed:** No executable tests; document validation performed through heading, identifier, contradiction, and legacy-text checks.
- **Test results:** Document validation passed.
- **Security checks:** Access control, immutable audit, provider resilience, privacy, deletion/anonymization, and incident requirements documented; no code scan applicable.
- **Performance checks:** Initial measurable targets documented; execution deferred to later testing phases.
- **Documentation updated:** This document.
- **Known issues:** Provider limits, legal/privacy review, and capacity planning remain pre-launch validation items.
- **Risks and dependencies:** Sections 6 and 7.
- **Acceptance criteria:** 5/5 satisfied.
- **Phase completion:** 100%.
- **Quality gate:** Passed.
- **Recommendation:** Proceed to Phase 2 planning/design only.
- **Implementation status:** No implementation started. Phase 2 implementation is not approved yet.

## 10. Phase 2 entry checklist

- Phase 2 must produce product scope, releases, epics, features, user stories, service boundaries, communication patterns, ADRs, database ownership, API contracts, event contracts, versioning, and migration strategy.
- Provider limits, legal/privacy review, and capacity planning remain pre-launch validation items.
- Phase 2 design must be reviewed, tested, documented, and approved through its quality gate.
- No coding may begin until the Phase 2 design quality gate is approved.
