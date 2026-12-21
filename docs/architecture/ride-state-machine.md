# Ride State Machine

```mermaid
stateDiagram-v2
 REQUESTED --> SEARCHING_DRIVER: request
 SEARCHING_DRIVER --> DRIVER_ASSIGNED: assign
 DRIVER_ASSIGNED --> DRIVER_ARRIVING: accept
 DRIVER_ARRIVING --> DRIVER_WAITING: arrive
 DRIVER_WAITING --> RIDE_STARTED: start
 RIDE_STARTED --> RIDE_COMPLETED: complete
 RIDE_COMPLETED --> PAYMENT_PENDING: finalize fare
 PAYMENT_PENDING --> PAYMENT_COMPLETED: payment success
 PAYMENT_PENDING --> PAYMENT_FAILED: payment failure
 REQUESTED --> CANCELLED_BY_PASSENGER: cancel
 SEARCHING_DRIVER --> CANCELLED_BY_PASSENGER: cancel
 DRIVER_ASSIGNED --> CANCELLED_BY_PASSENGER: cancel
 DRIVER_ASSIGNED --> CANCELLED_BY_DRIVER: reject/cancel
 SEARCHING_DRIVER --> CANCELLED_BY_SYSTEM: no driver
```

The target lifecycle requires command authorization, current-version and actor checks, transition audit, and approved v1 event behavior through the outbox. Invalid transitions return 409. Ride owns the authoritative state; payment states are future finance states linked after completion. The implemented Release 4 subset and its event limits are specified below.

## Release 5 implemented transitions

`REQUESTED → SEARCHING_DRIVER` is performed by the matching worker. An eligible offer acceptance performs `SEARCHING_DRIVER → DRIVER_ASSIGNED` in the same transaction as marking the driver BUSY, creating one assignment, audit, and outbox events. The PostgreSQL ride and driver-availability row locks serialize competing workers; a repeated acceptance of the accepted offer returns the assignment. A pending offer has a 20-second expiry. Rejection or expiry lets the worker offer the next eligible driver. No candidates produces `CANCELLED_BY_SYSTEM` and `NoDriverFound`/`RideCancelled` events.

The assigned driver may arrive (`DRIVER_ASSIGNED → DRIVER_ARRIVING → DRIVER_WAITING`), start (`DRIVER_WAITING → RIDE_STARTED`), complete (`RIDE_STARTED → RIDE_COMPLETED`), or cancel before start (`DRIVER_ASSIGNED/DRIVER_ARRIVING/DRIVER_WAITING → CANCELLED_BY_DRIVER`). The owning passenger may cancel from REQUESTED, SEARCHING_DRIVER, DRIVER_ASSIGNED, DRIVER_ARRIVING, or DRIVER_WAITING. Terminal states have no outgoing transitions. Every accepted command writes an audit row and outbox event; invalid commands return 409. Tracking is exposed only for an active owned ride.

Completion recalculates using the pinned pricing version. When current-trip telemetry has a positive, plausible accumulated distance and duration, it stores and uses those actual metrics; otherwise the estimate remains the fallback and actual fields stay null. The trip accumulator retains only current coordinates and totals, not detailed position history. Client optimistic-lock preconditions, persisted command keys, and transition/security tests passed the Release 5 gate. Route-provider and actual-distance accuracy validation remain pre-launch. Payment states shown in the design diagram remain out of scope.

## Release 4 implemented subset

`REQUESTED` is created by an authenticated PASSENGER. A PASSENGER may move an owned `REQUESTED` or `SEARCHING_DRIVER` ride to `CANCELLED_BY_PASSENGER` with a reason and expected version. The internal SYSTEM transition policy permits `REQUESTED → SEARCHING_DRIVER`, `REQUESTED/SEARCHING_DRIVER → CANCELLED_BY_SYSTEM`, and `REQUESTED/SEARCHING_DRIVER → FAILED`; no matching process invokes these internal transitions in Release 4. Terminal states have no outgoing transitions. Each persisted transition increments the version and writes an audit row. RideRequested and RideCancelled use the Ride transactional outbox. The post-assignment states in the diagram are future design only.
