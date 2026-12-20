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

## Release 4 implemented subset

`REQUESTED` is created by an authenticated PASSENGER. A PASSENGER may move an owned `REQUESTED` or `SEARCHING_DRIVER` ride to `CANCELLED_BY_PASSENGER` with a reason and expected version. The internal SYSTEM transition policy permits `REQUESTED → SEARCHING_DRIVER`, `REQUESTED/SEARCHING_DRIVER → CANCELLED_BY_SYSTEM`, and `REQUESTED/SEARCHING_DRIVER → FAILED`; no matching process invokes these internal transitions in Release 4. Terminal states have no outgoing transitions. Each persisted transition increments the version and writes an audit row. RideRequested and RideCancelled use the Ride transactional outbox. The post-assignment states in the diagram are future design only.
