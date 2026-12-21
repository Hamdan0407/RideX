# RideX MVP Kafka Event Contracts — v1

Envelope: `{eventId, eventType, eventVersion:"1", topic, producer, consumers[], correlationId, causationId, aggregateId, aggregateType, occurredAt, partitionKey, data, signature}`. Topics are `ridex.<domain>.v1`; partition key is aggregate ID; consumers use explicit groups and an event-ID inbox. Events are immutable and PII-minimized. Additive fields are backward compatible; breaking changes require a new version/topic. The Release 3 implementation currently uses five publisher attempts and a durable `FAILED` outbox state. The consumer DLQ topic is implemented; retention policy, Kafka access controls, and transport encryption require deployment validation.

| Event | Topic | Producer → consumers | Aggregate/data required | Ordering/PII |
|---|---|---|---|---|
| UserRegistered | identity | Identity → Passenger, Audit | userId, role | user order; restricted contact |
| DriverRegistered | driver | Driver → `driver-audit-projection` (Release 3); Admin (future) | driverId,userId | driver order; restricted |
| DriverDocumentsSubmitted | driver | Driver → `driver-audit-projection` (Release 3); Admin (future) | driverId,documentId,documentTypes | driver order; document metadata only |
| DriverDocumentApproved/Rejected/Deleted | driver | Driver → `driver-audit-projection` (Release 3) | driverId,documentId | driver order; no storage key |
| VehicleRegistered/Approved/Rejected | driver | Driver → `driver-audit-projection` (Release 3) | driverId,vehicleId,category? | vehicle order; restricted |
| DriverApproved/Rejected | driver | Driver → `driver-audit-projection` (Release 3); Ride (future) | driverId | driver order; restricted |
| DriverOnline/Offline | location | Driver → Matching, Audit | driverId,location? | driver order; location restricted |
| RideRequested | `ridex.ride.v1` | Ride → `ride-audit-projection` (Release 4); Matching/Notification later | rideId,status,category,pricingVersion | ride UUID order; no coordinates or passenger ID |
| DriverSearchStarted | matching | Matching → Audit | rideId,searchAttempt,radius | ride order |
| DriverOfferCreated/Expired | matching | Matching → Driver,Ride | rideId,driverId,offerId,expiresAt | offer order |
| DriverRejectedRide | matching | Driver → Matching,Ride | rideId,driverId,reason | ride order |
| DriverAssigned | ride | Ride → Driver,Passenger,Notification | rideId,driverId | ride order |
| DriverArrived | ride | Ride → Passenger,Notification | rideId,location | ride order; location restricted |
| RideCancelled | `ridex.ride.v1` | Ride → `ride-audit-projection` (Release 4); Payment/Notification later | rideId,status,cancellationActor,cancellationFeePaise | ride UUID order; reason retained in Ride audit only |
| RideStarted/Completed | ride | Ride → Payment,Notification,Audit (future) | rideId,actor,reason?,actuals? | ride order; not active in Release 4 |
| PaymentInitiated/Succeeded/Failed | finance | Payment → Ride,Ledger,Notification | paymentId,rideId,amount,status,providerRef? | payment order; financial restricted |
| RefundRequested/Completed | finance | Payment/Ledger → Audit,Notification | refundId,paymentId,amount,reason,status | finance order; financial restricted |
| RatingSubmitted | rating | Rating → Passenger,Driver,Audit | ratingId,rideId,score | ride order |
| NotificationRequested | notification | Ride/Payment/Ops → Notification | notificationId,recipientId,type,template,data | notification order; minimize PII |
| SupportCaseCreated | support | Support → Audit,Notification | caseId,rideId?,priority | case order; restricted |

Release 3 onboarding events are persisted transactionally in `onboarding_outbox` with the domain mutation. Event types are `DriverRegistered`, `DriverDocumentsSubmitted`, `DriverDocumentApproved`, `DriverDocumentRejected`, `DriverDocumentDeleted`, `VehicleRegistered`, `VehicleApproved`, `VehicleRejected`, `DriverApproved`, and `DriverRejected`, all `eventVersion: 1`, producer `driver-service`, and topic `ridex.driver.v1`. The publisher retries with bounded backoff, marks `publishedAt` only after broker acknowledgement, and records terminal failures in the outbox. The onboarding audit receipt consumer group `ridex-onboarding-audit-v1` uses the persistent event-ID inbox and writes a receipt in the same transaction. Malformed records are retried twice, then sent to `ridex.driver.v1.dlq.v1`.

The Release 3 outbox envelope declares only `driver-audit-projection`, which is the Driver-owned consumer in group `ridex-onboarding-audit-v1`. The Phase 2 catalog names future Admin and Ride consumers; these are design targets, not active Release 3 subscriptions. Adding them requires a separate deployment, contract, inbox, and integration gate under ADR-005. Document review events carry `driverId` and `documentId`; vehicle review events carry `vehicleId` and `driverId`; driver status events carry `driverId`.

`DriverProfileUpdated` is emitted when a driver changes the legal name through `PUT /api/v1/drivers/me`. Its v1 data carries `driverId` and `userId`, without the name or document content. It uses the same driver topic and inbox semantics. The profile update clears manual approval and may emit a driver status change event.

### Release 3 payload matrix

All rows use topic `ridex.driver.v1`, producer `driver-service`, declared consumer `driver-audit-projection`, event version `1`, and an aggregate UUID partition key. The production consumer validates these fields, required payload IDs, and the aggregate relationship. It accepts additive fields and persists `eventId`, correlation ID, and causation ID in the inbox/receipt transaction.

| Event | Aggregate | Required `data` | Producer evidence | Consumer evidence |
|---|---|---|---|---|
| DriverRegistered | Driver | driverId, userId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| DriverProfileUpdated | Driver | driverId, userId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| DriverDocumentsSubmitted | Driver | driverId, documentId, documentTypes | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| DriverDocumentApproved | Driver | driverId, documentId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| DriverDocumentRejected | Driver | driverId, documentId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| DriverDocumentDeleted | Driver | driverId, documentId | Release3ApiContractTests | Release3EventConsumerContractTests, StandaloneKafkaRestartTests |
| VehicleRegistered | Vehicle | driverId, vehicleId, category | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| VehicleApproved | Vehicle | driverId, vehicleId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| VehicleRejected | Vehicle | driverId, vehicleId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| DriverApproved | Driver | driverId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |
| DriverRejected | Driver | driverId | DriverOnboardingFlowTests | Release3EventConsumerContractTests |

The signed envelope is serialized JSON in the outbox payload. The publisher claims pending rows, waits for Kafka acknowledgement, then marks `PUBLISHED`; a failed send remains `PENDING` until the retry limit, after which it becomes `FAILED`. The inbox primary key is the event ID, and side effects execute in the same transaction as inbox insertion.

### Release 4 ride event contract addendum

`RideRequested` and `RideCancelled` use topic `ridex.ride.v1`, producer `ride-service`, aggregate type `Ride`, aggregate UUID as partition key, and declared consumer `ride-audit-projection` in group `ridex-ride-audit-v1`. The signature is HMAC-SHA256 with the runtime `RIDEX_RIDE_EVENT_SECRET`. Envelope fields follow the v1 definition above and are validated by the consumer. Payloads contain no coordinates, passenger ID, contact information, document content or payment data.

| Event | Required `data` | Transaction and receipt |
|---|---|---|
| RideRequested | `rideId`, `status:"REQUESTED"`, `category`, `pricingVersion` | Ride and outbox row commit together; publisher marks `PUBLISHED` after Kafka acknowledgement; consumer writes event-ID inbox and audit receipt atomically |
| RideCancelled | `rideId`, cancellation `status`, `cancellationActor`, `cancellationFeePaise:0` | Ride status/version, audit and outbox commit together; same publisher and inbox behavior |

The outbox claims with a lease and PostgreSQL `FOR UPDATE SKIP LOCKED`, retries with bounded exponential backoff, and enters `FAILED` after five failed attempts. Redelivery is safe through the persistent inbox. Invalid envelopes do not create receipts and are handled by the Kafka error handler and `ridex.ride.v1.dlq.v1`. Additive fields preserve v1 compatibility; breaking payload changes require a new topic/version. Matching, Notification and Payment subscriptions in the Phase 2 catalog are future design targets. No such consumer is active in Release 4.

Release 3 publisher contract: `ridex.driver.v1` is partitioned by aggregate UUID. The outbox envelope includes `eventId`, `eventType`, `eventVersion=1`, `topic`, `producer=driver-service`, `consumers`, `correlationId`, `causationId`, `aggregateId`, `aggregateType`, `occurredAt`, `partitionKey`, and `data`. Five failed attempts or a permanent delivery exception enter `FAILED`; the row remains queryable and can be audited and requeued through the ADMIN-only replay command. The inbox stores `eventId` with a unique primary key. The Driver-owned audit receipt consumer validates required payloads, signature, and event ID; nonempty causation/correlation values are enforced; Kafka ACL/TLS and retention are pre-launch deployment checks.

Every event requires the envelope fields above; optional fields are reason, providerReference, actualDistance, actualDuration, and location where relevant. Duplicate events produce no second side effect. Consumer groups are `<service>-v1`; replay is isolated to a new group and must not mutate money without reconciliation approval.

Release 3 event envelopes carry an HMAC-SHA256 signature over the JSON object with that field omitted. The producer and its Driver-owned consumer use a separately configured runtime secret (RIDEX_ONBOARDING_EVENT_SECRET); a missing or invalid signature produces no inbox or audit receipt and is retried and dead-lettered. The secret is never included in an event or log. This validates origin at the application layer; Kafka transport ACLs and encryption remain deployment controls to validate before launch.
### Release 5 matching and trip event addendum

Driver presence events `DriverOnline`, `DriverOffline`, and `DriverLocationUpdated` use `ridex.driver.v1`, aggregate type `Driver`, producer `driver-service`, and the existing signed envelope, post-commit publisher, persistent inbox, retry and DLQ policy. Their data carries `driverId`; the location event also carries `locationAt` but no coordinates.

Ride events `RideMatchingStarted`, `DriverOfferCreated`, `DriverOfferAccepted`, `DriverOfferRejected`, `DriverOfferExpired`, `DriverAssigned`, `DriverArrived`, `RideStarted`, `RideCompleted`, and `NoDriverFound` use `ridex.ride.v1`, aggregate type `Ride`, producer `ride-service`, ride UUID partition key, and the existing Ride outbox and audit consumer. Every payload carries `rideId`. Offer events carry `offerId`; offer creation and assignment carry `driverId`; lifecycle events carry the resulting status. `RideCancelled` also supports `CANCELLED_BY_DRIVER` with actor `DRIVER` and remains compatible with the Release 4 passenger/system payloads. The cancellation fee field is zero before assignment and for driver/system cancellation; passenger cancellation after assignment carries the configured fee. No payload carries passenger contact details, raw documents, payment data or route coordinates.

The existing `eventId`, `eventType`, `eventVersion`, `topic`, `producer`, `consumers`, `correlationId`, `causationId`, `aggregateId`, `aggregateType`, `occurredAt`, `partitionKey`, `data`, and signature envelope remains unchanged. Audit consumers insert the event-ID inbox row and receipt in one transaction; duplicate delivery produces no second receipt. `Release5EventContractTests` verifies the new producer/consumer contracts, and `Release5KafkaDeliveryTests` verifies real Kafka acknowledgement and persistent deduplication.

### Release 6 finance, rating, and notification events

`ridex.finance.v1`, `ridex.rating.v1`, and `ridex.notification.v1` preserve the signed v1 envelope. Producers are `finance-service`, `rating-service`, and `notification-service`; aggregate types are Payment, Rating, and Notification. The aggregate UUID is the partition key. The Release 6 outbox is committed with the domain mutation, claimed with a lease, retried with bounded backoff, and marked PUBLISHED only after Kafka acknowledgement. Five failed sends enter FAILED. Audit consumer group `ridex-release6-audit-v1` uses the persistent event-ID inbox and writes one receipt per event. Invalid consumer records use the configured retry and DLQ handler.

| Event | Required minimal data | Producer topic |
|---|---|---|
| PaymentInitiated, PaymentSucceeded, PaymentFailed | paymentId, rideId, status; amountPaise when initiated or succeeded | `ridex.finance.v1` |
| RefundRequested, RefundCompleted | refundId, paymentId, amountPaise, status; rideId on completion | `ridex.finance.v1` |
| RefundFailed | refundId, paymentId, rideId, amountPaise, status | `ridex.finance.v1` |
| PayoutCompleted | payoutId, paymentId, rideId, amountPaise, status | `ridex.finance.v1` |
| RatingSubmitted | ratingId, rideId, score | `ridex.rating.v1` |
| NotificationRequested | notificationId, recipientId, type | `ridex.notification.v1` |

Notification group `ridex-notification-v1` consumes signed `ridex.ride.v1` and `ridex.finance.v1` events independently, persists a notification event-ID inbox row with notification requests, and sends only to registered recipient devices. The outbox payloads exclude passwords, contact details, raw documents, device tokens, card data, and route coordinates. Additive fields are compatible within v1; breaking changes require a new version/topic.
