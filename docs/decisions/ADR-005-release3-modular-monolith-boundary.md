# ADR-005 — Release 3 modular monolith boundary

**Status:** Accepted for the Release 3 implementation; supersedes the separate-deployable assumption in Phase 2 for Identity and Driver onboarding only.

Release 3 runs Gateway, Identity, and Driver/Vehicle code in one Spring Boot deployable in the `gateway/` directory. This is a temporary modular monolith. The package and artifact name are historical; the deployable owns domain persistence and is not a routing-only gateway. The design is an explicit exception to the Phase 2 service topology, not evidence that independently deployable services already exist.

| Logical owner | Tables | Rules, APIs and events |
|---|---|---|
| Identity module | `users`, `refresh_tokens`, `audit_events` | Credentials, roles, tokens, identity profile, `/api/v1/auth/**`, `/api/v1/users/**` |
| Driver/Vehicle module | `drivers`, `vehicles`, `driver_documents`, `onboarding_audit_events`, `onboarding_outbox`, `onboarding_inbox`, `onboarding_event_receipts`, `onboarding_command_idempotency`, `onboarding_api_rate_limits` | Onboarding and verification, `/api/v1/drivers/**`, `/api/v1/admin/**` onboarding endpoints, read-only `/api/v1/support/drivers/**`, `ridex.driver.v1` producer and audit receipt consumer |
| Gateway module | no tables | Request routing, JWT enforcement, correlation ID, error envelope, rate limits |

The Driver module stores the Identity subject UUID as an opaque reference. It does not join, query, or constrain `users`. Identity does not query Driver tables. Admin and Support routes are adapters over Driver-owned rules and tables; neither owns a separate database. The onboarding audit table belongs to Driver, while the identity audit table belongs to Identity. The Driver outbox and its consumer inbox/receipts belong to Driver. No other module may mutate those tables. Flyway V1 belongs to Identity; V2–V8 belong to Driver. A package/source architecture test protects these invariants. Runtime database credentials currently have access to both logical modules because the deployable uses one datasource; this is a known limitation of the temporary topology.

The only active Release 3 downstream consumer is the Driver-owned audit receipt projection in group `ridex-onboarding-audit-v1`. Phase 2 catalog entries naming future Admin, Ride, and other consumers describe later independently deployable services; they are not deployed or declared in the Release 3 event envelope. Adding such a consumer requires its own contract, inbox, and integration gate. This avoids creating Release 4 ride behavior during Release 3.

Migration to independent deployment: (1) create separate Identity and Driver schemas and credentials with least privilege; (2) migrate V1 tables to Identity and V2–V8 tables to Driver with verified checksums and dual-read reconciliation; (3) route Identity and Driver APIs through a routing-only gateway; (4) replace the in-process subject reference with signed identity claims and service API/event communication; (5) move audit receipt consumption to the dedicated audit service with its own inbox; (6) remove cross-module datasource access and prove database grants in integration tests; (7) switch traffic with rollback to the monolith during an approved migration window. Until then, no cross-domain SQL, foreign key, or shared mutable table is permitted.

This exception does not approve Release 4 and does not waive Release 3 API/security quality gates.
