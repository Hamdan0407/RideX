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
