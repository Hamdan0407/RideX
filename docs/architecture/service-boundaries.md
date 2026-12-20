# Service Boundaries

| Service | Owns | Explicit non-responsibilities | Scale/availability |
|---|---|---|---|
| Gateway | routing, rate limits | business state | horizontal, 99.95% |
| Identity | credentials, tokens, roles | profiles, rides | horizontal, 99.9% |
| Passenger | passenger profile | auth, driver data | horizontal, 99.9% |
| Driver + Vehicle | driver status, verification, vehicles | matching decisions | horizontal, 99.9% |
| Ride | authoritative ride lifecycle | fare calculation, money ledger | high consistency, 99.95% |
| Pricing | fare configuration/calculation | payment capture | read-heavy, 99.9% |
| Matching + Location | eligibility, offers, live positions | ride ownership | independently scalable, 99.95% |
| Payment + Ledger | provider payment state and financial source of truth | ride state ownership | strong audit, 99.99% financial writes |
| Rating | ratings/reviews | identity ownership | horizontal, 99.9% |
| Notification | notification requests/delivery | ride decisions | queue-scaled, 99.9% |
| Admin/Support | operational commands/cases | direct database access | restricted, 99.9% |
| Audit | immutable audit records | mutable business state | append-scaled, 99.99% writes |

For MVP, Driver and Vehicle may share one deployable service/schema, and Payment and Wallet/Ledger may share one deployable service while retaining logical module ownership. This reduces operational overhead while preserving data boundaries. No service queries another service database.

## Release 3 deployed boundary

ADR-005 accepts a temporary modular monolith for Gateway, Identity, and Driver/Vehicle onboarding. The `gateway/` application is the one deployable; the table, rule, API, event, outbox, inbox, audit, and migration ownership is defined in [ADR-005](../decisions/ADR-005-release3-modular-monolith-boundary.md). The design table above remains the target topology for independent deployment. No Ride, Pricing, Payment, Matching, or other Release 4 service is implemented.

The Driver module treats `user_id` as an opaque JWT subject UUID and never joins Identity tables. Identity does not query Driver tables. Admin and Support onboarding routes call Driver-owned rules, and the only active Release 3 downstream event consumer is the Driver-owned audit receipt projection. Cross-domain reads after the split must use authenticated service APIs or versioned events; direct database access is prohibited. The current shared runtime datasource is an explicit temporary limitation and will be replaced by separate schemas and credentials during the migration steps in ADR-005.
