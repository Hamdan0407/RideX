# Database Ownership Matrix

| Service | Database/schema | Core entities | Retention |
|---|---|---|---|
| Identity | ridex_identity/identity | accounts, roles, refresh_tokens | account policy |
| Passenger | ridex_passenger/passenger | profiles, preferences | profile policy |
| Driver/Vehicle | ridex_driver/driver | drivers, documents, vehicles, availability | 7 years verification |
| Ride | ridex_ride/ride | rides, transitions, cancellation | 7 years |
| Pricing | ridex_pricing/pricing | fare_configs, estimates | audit history |
| Matching/Location | ridex_location/location | positions, offers | location 90 days |
| Payment/Ledger | ridex_finance/finance | payments, refunds, ledger_entries, payouts | 7 years |
| Rating | ridex_rating/rating | ratings | ride policy |
| Notification | ridex_notification/notification | notifications, deliveries | 1 year |
| Support/Admin | ridex_ops/ops | cases, admin_actions | 3 years/audit |
| Audit | ridex_audit/audit | audit_events | 7 years |

No shared tables or cross-database queries are permitted. Documents use private object storage with metadata in Driver service.

## Release 4 logical ownership in the temporary modular monolith

ADR-005 permits one deployable and PostgreSQL database while preserving table ownership. Flyway V9 creates Pricing-owned `pricing_rules`, `active_pricing_rules`, `pricing_rule_activations`, and `fare_estimates`. Ride owns `rides`, `ride_audit_events`, `ride_outbox`, `ride_event_inbox`, `ride_event_receipts`, and `ride_command_idempotency`; V10 adds Ride-owned `ride_api_rate_limits`. Ride stores an immutable fare snapshot and estimate UUID but has no foreign key into Pricing's tables. Pricing never queries Ride's tables. Neither module accesses Identity or Driver tables directly. Splitting these logical owners into physical databases requires data migration and contract verification before separate deployments.
## Release 5 logical ownership

Driver owns `driver_availability` and `driver_availability_audit`; the current location lives in this Driver-owned record and the PostGIS geography column. Redis GEO is a derived, disposable index. Ride/Matching owns `ride_matching_attempts`, `driver_offers`, `ride_assignments`, `trip_tracking_metadata`, the new ride status and completion columns, and `ride_audit_events`. Trip metadata keeps only the latest point, start/last timestamps and aggregate distance; detailed position history is not persisted. V11 adds portable matching tables and columns; Java migration V12 adds the PostgreSQL PostGIS extension, geography column and GiST index; V13 adds trip metadata. No applied V1–V10 migration was edited. The current modular monolith uses one physical PostgreSQL database with these logical ownership boundaries under ADR-005 and ADR-006; separate deployments still require a later migration and gate.
