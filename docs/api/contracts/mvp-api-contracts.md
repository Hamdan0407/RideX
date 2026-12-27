# RideX MVP API Contracts — `/api/v1`

All operations use JSON, UTC RFC3339 timestamps, UUIDs, `Authorization: Bearer`, `X-Correlation-Id`, and `Idempotency-Key` for commands. Standard error: `{code,message,details,correlationId}`. Validation failures are 400, unauthenticated 401, forbidden/ownership 403, missing 404, conflict/state mismatch 409, rate limit 429, provider/dependency failure 503. Commands are retried only with the same idempotency key; safe reads use a 2s service timeout and bounded jittered retry. Every mutation emits an audit record when it affects identity, verification, rides, money, or operations.

## Reusable schemas

```yaml
User: {id: uuid, role: [PASSENGER,DRIVER,ADMIN,SUPPORT], email: string, phone: string, status: string, createdAt: datetime}
Passenger: {userId: uuid, displayName: string, preferredLanguage: EN, rating: number}
Driver: {id: uuid, userId: uuid, status: [PENDING,APPROVED,SUSPENDED], rating: number, documentsStatus: string}
Vehicle: {id: uuid, driverId: uuid, category: [BIKE,MINI,SEDAN], registrationNumber: string, status: string}
Location: {latitude: number, longitude: number, accuracyMeters: number, recordedAt: datetime}
FareBreakdown: {baseFare: money, distanceFare: money, timeFare: money, bookingFee: money, tax: money, surge: money, waitingFee: money, discount: money, total: money, currency: INR, pricingVersion: string}
FareEstimate: {estimateId: uuid, pickup: Location, destination: Location, category: string, breakdown: FareBreakdown, expiresAt: datetime}
Ride: {id: uuid, passengerId: uuid, driverId: uuid|null, category: string, pickup: Location, destination: Location, status: string, fare: FareBreakdown|null, version: integer, createdAt: datetime}
Payment: {id: uuid, rideId: uuid, method: [CASH,RAZORPAY], status: string, amount: money, currency: INR, providerReference: string|null}
Refund: {id: uuid, paymentId: uuid, amount: money, reason: string, status: string}
Rating: {id: uuid, rideId: uuid, score: integer, comment: string|null}
Notification: {id: uuid, type: string, channel: [FCM], status: string, createdAt: datetime}
SupportCase: {id: uuid, rideId: uuid|null, subject: string, status: string, priority: string}
Pagination: {page: integer, size: integer, totalElements: integer, totalPages: integer}
```

## Contract catalog

| ID | Method/path | Auth/role | Request → response | Validation, ownership, limits |
|---|---|---|---|---|
| API-AUTH-001 | POST `/auth/register` | public | email/phone/password/role → User | allowed roles only; 5/min/IP; audit |
| API-AUTH-002 | POST `/auth/login` | public | credentials → access/refresh tokens | 10/min/account; Argon2; audit |
| API-AUTH-003 | POST `/auth/refresh` | refresh token | refreshToken → rotated tokens | replay invalidates family; idempotent |
| API-PASS-001 | GET/PATCH `/passengers/me` | passenger | profile → Passenger | own resource; 30/min; audit PATCH |
| API-DRIVER-001 | POST `/drivers/applications` | passenger/driver | legalName → DriverView | one application per subject; repeat returns existing; audit |
| API-DRIVER-002 | POST `/drivers/me/documents` | passenger/driver | documentType/storageKey/mimeType/fileSize/expiryDate → empty 200 | driver document types; expiry required for licence; private storage; audit |
| API-VEHICLE-001 | POST `/drivers/me/vehicles` | passenger/driver | VehicleRequest → VehicleView | unique registration; own driver; audit |
| API-DRIVER-003 | PUT `/drivers/me/availability` | driver | online:boolean/location → status | approved driver; 10/sec; audit |
| API-FARE-001 | POST `/rides/estimate` | passenger | pickup/destination/category → FareEstimate | Chennai/service area; 30/min; persists estimate/version in Pricing |
| API-RIDE-001 | POST `/rides` | passenger | pickup/destination/category → Ride | calculates fresh estimate; 10/min; idempotent; own passenger |
| API-RIDE-002 | GET `/rides/{rideId}` | owning passenger/admin | — → Ride | ownership or ADMIN; 60/min; support case access deferred |
| API-RIDE-003 | POST `/rides/{rideId}/cancel` | owning passenger | reason,expectedVersion → Ride | state/actor rule; idempotent; audit; driver/admin cancellation deferred |

| API-RIDE-004 | POST `/rides/{rideId}/accept` or `/reject` | assigned driver | — → Ride | offer ownership/expiry; idempotent; audit |
| API-RIDE-005 | POST `/rides/{rideId}/arrive` | assigned driver | location → Ride | DRIVER_ARRIVING only; audit |
| API-RIDE-006 | POST `/rides/{rideId}/start` | assigned driver | location → Ride | passenger presence/valid state; audit |
| API-RIDE-007 | POST `/rides/{rideId}/complete` | assigned driver | actualDistance/actualDuration → Ride | final fare recalculation; audit |
| API-LOC-001 | POST `/rides/{rideId}/locations` | assigned driver | Location → 202 | ride membership; 10/sec; no retry except same key |
| API-PAY-001 | POST `/payments` | passenger | rideId/method → Payment | ride owner; idempotency required; audit |
| API-PAY-002 | POST `/payments/callbacks/razorpay` | provider signature | provider payload → Payment | signature/replay validation; 5s timeout; audit |
| API-PAY-003 | POST `/payments/{paymentId}/refunds` | support/admin | amount/reason → Refund | authorized role; ledger transaction; audit |
| API-RATE-001 | POST `/rides/{rideId}/ratings` | passenger/driver | score/comment → Rating | completed ride, one per party; audit |
| API-NOTIF-001 | GET `/notifications` | authenticated | page params → Notification[]/Pagination | own records; 60/min |
| API-SUPPORT-001 | POST `/support/cases` | authenticated | subject/rideId/details → SupportCase | ride ownership or support role; audit |
| API-ADMIN-001 | POST `/admin/drivers/{driverId}/approve` or `/reject` | admin | reason for rejection → empty 200 | explicit approval/rejection; immutable audit |
| API-ADMIN-002 | GET `/admin/rides` | admin/support | filters/page → Ride[]/Pagination | restricted fields; 30/min; audit access |

Release 7 operations routes use `/api/v1`. Authenticated passengers and drivers may create and read their own support cases, add public notes, and close their cases. ADMIN and SUPPORT_AGENT may list, read, assign, resolve, and close cases, and add internal notes. `POST /support/cases` accepts an optional owned `rideId`, `category`, `subject`, `description`, and optional `priority`; `Idempotency-Key` can be supplied. A nonowner is denied. `GET /support/cases` lists scoped cases and `GET /support/cases/{caseId}` includes permitted notes. `POST /support/cases/{caseId}/notes` accepts `{note,internalOnly}`. Staff commands use `/assign`, `/resolve`, and `/close` on the same case path. ADMIN alone can read `/admin/audit-logs`. Staff can inspect `/admin/rides` or `/support/rides` and the matching `/{rideId}/timeline` route. Ride lists accept status, passengerId, driverId, page, and size filters.

All path identifiers are UUIDs; money is non-negative integer minor INR units; coordinates are range-validated; pagination is bounded to 100. Provider callbacks return 200 only after durable idempotent acceptance.

## Release 3 onboarding administration

### Implemented Release 3 endpoint details

All paths below are prefixed `/api/v1`. Requests and responses use JSON, UUID path IDs, `Authorization: Bearer`, and `X-Correlation-Id`; mutations produce an immutable onboarding audit record and transactional outbox event. The standard error envelope is `{code,message,details,correlationId}`. Invalid input returns 400, missing row 404, invalid state/expired prerequisite 409, missing token 401, and insufficient role 403.

| Method/path | Role | Request | Response | Ownership / validation |
|---|---|---|---|---|
| POST `/drivers/applications` | passenger/driver | `legalName` (1–160 chars) | DriverView | one profile per subject; repeat returns existing |
| GET `/drivers/me` | passenger/driver | none | DriverView | subject only |
| PUT `/drivers/me` | passenger/driver | `legalName`, `expectedVersion` | DriverView with incremented version | subject only; stale version 409; repeat same value idempotent; audit and outbox |
| GET `/drivers/me/status` | passenger/driver | none | `{status}` | subject only |
| GET `/drivers/me/documents` | passenger/driver | none | document metadata list | subject only; storage keys excluded |
| GET `/drivers/me/vehicles` | passenger/driver | none | VehicleView list | subject only; registration number excluded |
| GET `/drivers/me/vehicles/{vehicleId}` | passenger/driver | none | VehicleView | subject owns vehicle |
| POST `/drivers/me/documents` | passenger/driver | DocumentRequest | empty 200 | owner; driver types only; MIME and size allowlist; safe storage key; licence expiry required |
| DELETE `/drivers/me/documents/{documentId}` | passenger/driver | `Idempotency-Key` | empty 200 | own document only; removes Driver-owned metadata, audits and emits `DriverDocumentDeleted` |
| POST `/drivers/me/vehicles` | passenger/driver | VehicleRequest | VehicleView | owner; BIKE/MINI/SEDAN; unique registration |
| PUT `/drivers/me/vehicles/{vehicleId}` | passenger/driver | VehicleRequest | VehicleView | owner; only rejected vehicle; registration number immutable |
| POST `/drivers/me/vehicles/{vehicleId}/documents` | passenger/driver | DocumentRequest | empty 200 | vehicle owner; vehicle types only; insurance and pollution expiry required |
| GET `/admin/drivers` | admin | `status,page,size,sort` | `{items,page}` | page ≥0, size 1–100, status allowlist, `createdAt,asc` or `createdAt,desc` |
| GET `/admin/drivers/{driverId}` | admin | none | DriverView | restricted metadata |
| GET `/admin/drivers/{driverId}/documents` | admin | none | document metadata list | no storage key or file content |
| GET `/admin/documents/{documentId}` | admin | none | document metadata | no storage key or file content |
| GET `/admin/vehicles` | admin | optional `status,page,size,sort` | `{items,page}` | status allowlist; size 1–100; safe created-at sort; restricted metadata |
| GET `/admin/vehicles/{vehicleId}` | admin | none | VehicleView | restricted metadata |
| POST `/admin/documents/{documentId}/approve` | admin | `If-Match`, `Idempotency-Key` | document metadata | only SUBMITTED/UNDER_REVIEW, not expired; repeated approve idempotent |
| POST `/admin/documents/{documentId}/reject` | admin | `If-Match`, `Idempotency-Key`, `reason` | document metadata | nonblank reason; repeated reject idempotent |
| POST `/admin/vehicles/{vehicleId}/approve` | admin | `If-Match`, `Idempotency-Key` | VehicleView | required approved unexpired vehicle documents |
| POST `/admin/vehicles/{vehicleId}/reject` | admin | `If-Match`, `Idempotency-Key`, `reason` | VehicleView | nonblank reason; repeated reject idempotent |
| POST `/admin/drivers/{driverId}/approve` | admin | `If-Match`, `Idempotency-Key` | empty 200 | all required driver and vehicle documents approved and current; manual approval flag |
| POST `/admin/drivers/{driverId}/reject` | admin | `If-Match`, `Idempotency-Key`, `reason` | empty 200 | nonblank reason; repeated reject idempotent |
| POST `/admin/onboarding/outbox/{eventId}/replay` | admin | `Idempotency-Key` | `{status:"PENDING"}` | only terminal `FAILED` event; audited; same event ID is retried |
| GET `/support/drivers/{driverId}` | support/admin | none | restricted DriverView | read only |
| GET `/support/drivers/{driverId}/documents` | support/admin | none | document metadata list | read only, no storage key |
| GET `/support/drivers/{driverId}/timeline` | support/admin | none | audit timeline | read only |

Release 3 command requests require an `Idempotency-Key` containing 8–100 letters, digits, underscores, or hyphens. The key is scoped to the authenticated subject and bound to the HTTP method, path, and JSON command body. A successful response, domain mutation, audit row, and outbox event commit atomically with the key; replay returns the stored response, while key reuse with a different request returns 409. Read endpoints allow 60 requests per minute per subject and route; commands allow 30. Exceeding the limit returns 429 with the standard error envelope. Admin driver and vehicle listings return `{items,page}`; `page` contains `page`, `size`, `totalElements`, and `totalPages`. Sort is limited to `createdAt,asc` or `createdAt,desc`.

Admin document, vehicle, and driver approval/rejection commands require `If-Match` containing the current numeric row version. A stale version returns 409. Missing or invalid preconditions return 400. The response includes the incremented version for document and vehicle reviews; driver detail provides the current version. Document deletion removes Driver-owned metadata; external object-store deletion still requires provider integration and retention policy validation. The endpoint verification map below links each route to direct flow evidence and the shared error/role matrix.

`POST /api/v1/drivers/me/vehicles/{vehicleId}/documents` accepts the same metadata schema as driver document submission, requires the authenticated owner of the vehicle, and only allows `VEHICLE_REGISTRATION_CERTIFICATE`, `INSURANCE`, or `POLLUTION_CERTIFICATE`. It returns an accepted submission without exposing the storage key in read responses. Invalid type, MIME, size, ownership, or path returns an error envelope.

`/admin/**` is restricted to ADMIN; SUPPORT_AGENT reads through `/support/**`. The client version, idempotency key, sort allowlist, pagination envelope, and rate limits above are enforced by the Release 3 implementation. SUPPORT_AGENT cannot mutate verification.

### Release 3 API test mapping

| Endpoint group | Direct evidence | Covered controls |
|---|---|---|
| Driver application, profile read/update, status | DriverOnboardingFlowTests, Release3ApiContractTests | persisted `Idempotency-Key`, schema/role/error matrix |
| Driver/vehicle document submit and read, vehicle register/list/detail/resubmit | DriverOnboardingFlowTests, Release3ApiContractTests | validation, ownership, response redaction, deletion and version preconditions |
| Admin driver/document/vehicle list and detail | DriverOnboardingFlowTests, Release3ApiContractTests, OnboardingSecurityTests | pagination envelope, safe sort/status filters, role/error cases |
| Admin document/vehicle/driver approval and rejection | DriverOnboardingFlowTests, OnboardingSecurityTests, PostgresMigrationTests | client version preconditions and persisted idempotency key |
| Support driver status, documents, and timeline reads | DriverOnboardingFlowTests, OnboardingSecurityTests | read-only role boundary and field redaction |

### Release 3 endpoint verification map

`DriverOnboardingFlowTests` exercises the successful owned flow and response shape. `Release3ApiContractTests` checks route authentication and role boundaries for all commands and reads, the standard error envelope, input validation, pagination, idempotency, rate limiting, client versions, document deletion, and ownership. `OnboardingSecurityTests` adds JWT and support denial checks. The following rows identify each route's direct flow assertion; the cross-cutting test classes apply to every route in their method/role matrices.

| Endpoint | Direct success or transition evidence |
|---|---|
| POST `/drivers/applications` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments; Release3ApiContractTests.idempotencyKeyIsRequiredPersistedAndBoundToRequest |
| GET `/drivers/me` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| PUT `/drivers/me` | DriverOnboardingFlowTests.driverProfileUpdateIsOwnedVersionedAuditedAndIdempotent |
| GET `/drivers/me/status` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| POST `/drivers/me/documents` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/drivers/me/documents` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| DELETE `/drivers/me/documents/{documentId}` | Release3ApiContractTests.documentDeletionIsOwnedAuditedIdempotentAndRecalculates |
| POST `/drivers/me/vehicles` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/drivers/me/vehicles` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/drivers/me/vehicles/{vehicleId}` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| PUT `/drivers/me/vehicles/{vehicleId}` | DriverOnboardingFlowTests.rejectedVehicleCanBeResubmittedButExpiredVehicleDocumentBlocksApproval |
| POST `/drivers/me/vehicles/{vehicleId}/documents` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/admin/drivers` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments; Release3ApiContractTests.routeAuthenticationRoleAndPaginationMatrix |
| GET `/admin/drivers/{driverId}` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/admin/drivers/{driverId}/documents` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/admin/documents/{documentId}` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| POST `/admin/documents/{documentId}/approve` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments; Release3ApiContractTests.adminReviewRequiresClientVersionAndRejectsStaleVersion |
| POST `/admin/documents/{documentId}/reject` | DriverOnboardingFlowTests.rejectionRequiresReasonAndResubmissionCanBeApproved |
| GET `/admin/vehicles` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments; Release3ApiContractTests.routeAuthenticationRoleAndPaginationMatrix |
| GET `/admin/vehicles/{vehicleId}` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| POST `/admin/vehicles/{vehicleId}/approve` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| POST `/admin/vehicles/{vehicleId}/reject` | DriverOnboardingFlowTests.rejectedVehicleCanBeResubmittedButExpiredVehicleDocumentBlocksApproval |
| POST `/admin/drivers/{driverId}/approve` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| POST `/admin/drivers/{driverId}/reject` | DriverOnboardingFlowTests.rejectedDriverRemainsRejectedUntilNewSubmission |
| GET `/support/drivers/{driverId}` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/support/drivers/{driverId}/documents` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| GET `/support/drivers/{driverId}/timeline` | DriverOnboardingFlowTests.driverApprovalRequiresDriverAndVehicleDocuments |
| POST `/admin/onboarding/outbox/{eventId}/replay` | OnboardingOutboxTests.failedEventCanBeAuditedAndReplayedWithoutChangingItsEventId; Release3ApiContractTests.everyRelease3MutationRouteEnforcesAuthenticationAndRole |

### Release 4 implemented API contract addendum

Release 4 authorization selects `POST /api/v1/rides/estimate` as the estimate route. The estimate operation persists a Pricing-owned immutable estimate snapshot and version. The Release 4 create request does not accept `paymentMethod` because payment is a later release. Money fields are integer INR paise. Unknown input fields, including passenger-supplied amounts or distances, are rejected with 400. The future `/fares/estimates` route, payment method on ride creation, and driver/support/admin ride commands from the Phase 2 target design require separate approval and contracts before implementation.

| Route | Request | Response | Access and status |
|---|---|---|---|
| POST `/api/v1/rides/estimate` | `{category: BIKE\|MINI\|SEDAN, pickup:{latitude,longitude}, destination:{latitude,longitude}}` | `{estimateId,currency:"INR",vehicleCategory,estimatedDistanceMeters,estimatedDurationSeconds,fare:{baseFare,distanceFare,timeFare,bookingFee,tax,surgeAmount,waitingFee,discount,totalEstimatedFare},pricingVersion,expiresAt,estimate:true}` | PASSENGER; 200; 30/min; 400 validation; 503 missing pricing configuration |
| POST `/api/v1/rides` | same route fields; `Idempotency-Key` required | Ride view with `REQUESTED`, estimate snapshot, UUID, passenger ID, timestamps and version | PASSENGER; 201; 10/min; 400/409/429/503 |
| GET `/api/v1/rides/{rideId}` | ride UUID | Ride view | owning PASSENGER or ADMIN; 200/404; 60/min. Foreign passenger IDs return 404 |
| GET `/api/v1/rides/{rideId}/timeline` | ride UUID; page/size | paged audit records `{id,rideId,actorId,action,fromStatus,toStatus,reason,correlationId,createdAt}` | owning PASSENGER or ADMIN; 200/404; 60/min |
| GET `/api/v1/rides` | `page=0`, `size=20` (1–100), optional status, `sort=createdAt,desc\|createdAt,asc` | `{items,page:{page,size,totalElements,totalPages}}` | PASSENGER own history; 200; 60/min |
| POST `/api/v1/rides/{rideId}/cancel` | `{reason,expectedVersion}` and `Idempotency-Key` | updated Ride view | owning PASSENGER; 200; 10/min; 404 foreign ride; 409 terminal/version conflict |

Ride view contains `id`, `passengerId`, `vehicleCategory`, `pickup`, `destination`, `status`, `estimate`, `cancellationFee` (paise), `cancellationActor`, `cancellationReason`, `cancelledAt`, `createdAt`, `updatedAt`, `version`, and `correlationId`. All responses use `X-Correlation-Id`; errors use `{code,message,details,correlationId}`. ADMIN read by ID is allowed. SUPPORT_AGENT ride read requires case scope under the access matrix; because Release 4 has no support-case workflow, SUPPORT_AGENT receives 403. ADMIN mutation and driver-assigned operations are future work. The estimate route calculates distance/duration server side using the provisional route baseline in the pricing design; launch provider validation remains required.
### Release 5 matching and trip API addendum

All paths below are prefixed `/api/v1`. JSON error responses use the existing `{code,message,details,correlationId}` envelope. Bearer JWT and server-side ownership checks apply. Driver commands use the authenticated subject to resolve the driver; callers cannot supply another driver ID. New Release 5 POST commands require `Idempotency-Key` (8–100 allowed characters) and numeric `If-Match` row version. Replaying the same key and body returns the stored response; a mismatched key use or stale version returns 409. `Release5ApiRideFlowTests`, `Release5ApiSecurityTests`, and `Release5DriverPresenceTests` verify these contracts.

| Method and path | Role | Request | Response and rule |
|---|---|---|---|
| POST `/drivers/me/online` | DRIVER | empty | Presence `{driverId,state,lastSeenAt,locationAt,version}`; approved driver only |
| POST `/drivers/me/offline` | DRIVER | empty | Presence; BUSY driver denied |
| GET `/drivers/me/availability` | DRIVER | empty | Own presence |
| POST `/drivers/me/location` | DRIVER | `{latitude,longitude,observedAt}` | Own presence; finite coordinate bounds, timestamp within 60 seconds of server time and no more than five seconds ahead, two-second update throttle, online or busy only |
| GET `/drivers/me/offers` | DRIVER | empty | Up to 100 own offers, newest first |
| GET `/drivers/me/offers/{offerId}` | DRIVER | empty | Own offer or 404 |
| POST `/drivers/me/offers/{offerId}/accept` | DRIVER | empty | `{rideId,driverId,status}`; 20-second expiry, atomic assignment, repeat acceptance returns current assignment |
| POST `/drivers/me/offers/{offerId}/reject` | DRIVER | empty | Own offer; repeat rejection returns prior result; matcher advances on next poll |
| POST `/drivers/me/rides/{rideId}/arrive` | DRIVER | empty | Assigned driver's trip state; moves to DRIVER_WAITING |
| POST `/drivers/me/rides/{rideId}/start` | DRIVER | empty | Assigned driver's trip state; moves to RIDE_STARTED |
| POST `/drivers/me/rides/{rideId}/complete` | DRIVER | empty | Assigned driver's trip state; moves to RIDE_COMPLETED |
| POST `/drivers/me/rides/{rideId}/cancel` | DRIVER | `{reason}` (nonblank, at most 500 characters) | Assigned driver's trip state; moves to CANCELLED_BY_DRIVER where allowed, retaining the reason in the ride and audit |
| GET `/rides/{rideId}/driver` | PASSENGER | empty | `{driverId,vehicleCategory}` from the owned ride's assignment; no driver legal name or document data |
| GET `/rides/{rideId}/tracking` | PASSENGER | empty | Current driver coordinates only while the owned ride is active |

The existing passenger ride GET and cancellation commands remain versioned. Cancellation now permits pre-start assigned states, releases an active assignment, cancels pending offers, and publishes `RideCancelled`. A passenger cancellation after assignment records the configured `RIDEX_CANCELLATION_FEE_PAISE` in the ride and event; cancellation before assignment and driver/system cancellations record zero. The test profile uses a 2,500-paise fixture, while the approved launch fee remains to be configured. Arrival, start, completion, rejection, and acceptance are state-idempotent; stale or invalid state returns 409, unauthorized role returns 403, and an unrelated offer or ride returns 404. The Release 5 gate result and test counts are in the quality-gate report.

### Release 6 finance and engagement API addendum

The Release 6 commands use the same `/api/v1` prefix, correlation header, error envelope, and persisted `Idempotency-Key` convention. Money is integer paise in INR. Payment and refund records never expose credentials, device tokens, or raw provider callbacks. A payment can be created only after the owned ride is completed and has a final fare. Cash begins `PENDING` and becomes `CAPTURED` only after the assigned driver confirms collection; online payment begins `PENDING`, receives a Razorpay order asynchronously, and changes state only on a verified provider webhook. A configured category commission rule is required. No production rate or commission is hardcoded.

| Method and path | Authorization | Request and result | Rule |
|---|---|---|---|
| POST `/payments` | PASSENGER | `{rideId,method:CASH\|RAZORPAY}` → Payment | Completed owned ride, one payment per ride, idempotency key |
| GET `/payments/{id}` | owning PASSENGER | Payment | Other passenger receives 404 |
| POST `/payments/{id}/retry` | owning PASSENGER | `If-Match`, idempotency key → Payment | FAILED online attempt only; new provider order and preserved attempt history |
| POST `/payments/{id}/cash-collected` | assigned DRIVER | `If-Match`, idempotency key → Payment | Own completed ride; pending cash only; ledger and outbox atomic |
| POST `/payments/callbacks/razorpay` | signed provider | Raw webhook, `X-Razorpay-Signature`, `X-Razorpay-Event-Id` → Payment | HMAC over raw bytes, event-ID dedup, provider amount/currency/reference match |
| POST `/payments/{id}/refunds` | ADMIN or SUPPORT_AGENT | `{amountPaise,reason}` → Refund | Captured payment; total pending/completed refunds cannot exceed capture; audit |
| POST `/payments/{id}/refunds/{refundId}/settle-cash` | ADMIN or SUPPORT_AGENT | `{reference}` → Refund | Recorded cash disbursement reference, ledger and audit |
| POST `/payments/{id}/payouts/settle` | ADMIN | `{reference}` → Payout | Pending payout only; unique settlement reference, ledger and audit |
| POST `/finance/commissions/{category}` | ADMIN | `{basisPoints,reason}`, `If-Match` → Rule | Bike/Mini/Sedan, 0–10000 basis points, version conflict 409, immutable activation audit |
| POST `/rides/{rideId}/ratings` | owning PASSENGER or assigned DRIVER | `{score:1..5,comment?}` → Rating | Completed ride, at most one rating per party; same content replay returns existing |
| GET `/notifications` | authenticated recipient | `page,size` → own Notification list | Page starts at 0, size 1–100, no device token exposed |
| POST `/notifications/devices` | authenticated recipient | `{token}` → registration acknowledgement | Encrypted token storage; idempotency key |
| POST `/notifications/devices/revoke` | authenticated recipient | `{token}` → revocation acknowledgement | Own token only; idempotency key |

Razorpay order creation and refund submission are asynchronous. The returned payment may have a null `providerReference` until the order is accepted. `SENT` notification status means FCM accepted the message, not that the phone displayed it. Provider credentials, commission values, and FCM service-account credentials are deployment configuration; test fixtures are not launch values.
