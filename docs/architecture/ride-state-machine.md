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

Every transition is command-authorized, validates current version and actor ownership, writes a transition/audit record, emits the corresponding v1 event through outbox, and returns the prior result for duplicate idempotency keys. Invalid transitions return 409. Ride owns the authoritative state; payment states are terminal finance states linked after completion.
