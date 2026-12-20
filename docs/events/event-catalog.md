# Event Catalog

| Domain | v1 events |
|---|---|
| Identity/driver | UserRegistered, DriverRegistered, DriverProfileUpdated, DriverDocumentsSubmitted, DriverDocumentApproved, DriverDocumentRejected, DriverDocumentDeleted, VehicleRegistered, VehicleApproved, VehicleRejected, DriverApproved, DriverRejected, DriverOnline, DriverOffline |
| Ride/matching | RideRequested, DriverSearchStarted, DriverOfferCreated, DriverOfferExpired, DriverRejectedRide, DriverAssigned, DriverArrived, RideStarted, RideCompleted, RideCancelled |
| Finance | PaymentInitiated, PaymentSucceeded, PaymentFailed, RefundRequested, RefundCompleted |
| Engagement/ops | RatingSubmitted, NotificationRequested, SupportCaseCreated |

Each event uses the envelope and rules in `event-standards.md`; topic retention is 7 days operationally, with audit/ledger projections retained by policy.

Release 3 driver onboarding publishes to `ridex.driver.v1`. The `ridex-onboarding-audit-v1` consumer group validates the envelope and records one durable receipt per event ID using the transactional inbox. Malformed records are retried twice and then sent to `ridex.driver.v1.dlq.v1`. Outbox publication uses five bounded attempts before the outbox row enters `FAILED`; this is a separate producer failure path.

The Release 3 envelope declares `driver-audit-projection` as its sole active consumer. It belongs to the Driver module in the temporary modular monolith (ADR-005). Admin, Ride, and dedicated Audit consumers in the Phase 2 design catalog are future subscriptions and are not declared as active Release 3 consumers.
