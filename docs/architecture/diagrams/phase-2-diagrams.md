# RideX Phase 2 Architecture Diagrams

## System context
```mermaid
flowchart LR
P[Passenger Flutter] --> G[API Gateway]
D[Driver Flutter] --> G
O[Admin/Support] --> G
G --> S[Spring Boot services]
S --> Maps[Google Maps adapter]
S --> Pay[Razorpay adapter]
S --> FCM[FCM adapter]
```
The gateway is the only public backend entry point; adapters isolate providers.

## Container architecture
```mermaid
flowchart TB
App[Flutter]-->GW[Gateway]-->IAM[Identity]
GW-->Core[Passenger, Driver+Vehicle, Ride, Pricing]
Core-->M[Matching+Location]
Core-->F[Payment+Ledger]
Core-->N[Notification]
Core-->O[Admin+Support+Audit]
Core<-->K[(Kafka)]
M<-->R[(Redis GEO derived)]
Core-->DB[(PostgreSQL/PostGIS per service)]
```
Driver/Vehicle and Payment/Ledger are consolidated MVP deployables with logical ownership.

## Service dependency
```mermaid
flow LR
Gateway-->Identity
Gateway-->Ride
Ride-->Pricing
Ride-->Matching
Matching-->Location
Ride-->PaymentLedger
Ride-->Notification
All[All services]-->Audit
Ride-.events.->Kafka[(Kafka)]
```
Critical flows use short synchronous calls and durable Kafka events; no database sharing.

## Deployment
```mermaid
flow TB
Internet-->WAF-->Gateway
subgraph Private cluster
 Services[Spring Boot services]
 WS[WebSocket/STOMP]
 Kafka[(Kafka)]
 Redis[(Redis)]
 DB[(Managed PostgreSQL/PostGIS)]
end
Gateway-->Services
Services-->WS
Services<-->Kafka
Services<-->Redis
Services-->DB
Services-->Obs[Logs/Metrics/Traces]
```
Public ingress is isolated from private services and data stores.

## Passenger ride request
```mermaid
sequenceDiagram
Passenger->>Gateway: POST estimate
Gateway->>Pricing: estimate
Pricing-->>Gateway: FareEstimate
Passenger->>Gateway: POST ride + idempotency
Gateway->>Ride: create
Ride->>Ride: persist + outbox
Ride-->>Passenger: 201 REQUESTED
Ride->>Kafka: RideRequested
Kafka->>Matching: consume
```

## Driver matching
```mermaid
sequenceDiagram
Matching->>Redis: GEO eligible drivers
Matching->>Redis: acquire expiring lock
Matching->>Kafka: DriverOfferCreated
Driver->>Gateway: accept/reject
Gateway->>Ride: validate offer/version
Ride->>Kafka: DriverAssigned or DriverRejectedRide
```

## Active-trip tracking
```mermaid
sequenceDiagram
Driver->>Gateway: location update
Gateway->>Location: validate freshness
Location->>PostGIS: authoritative position
Location->>Redis: derived GEO update
Location-->>WS: STOMP update
WS-->>Passenger: location + sequence
```

## Payment completion
```mermaid
sequenceDiagram
Ride->>Payment: finalize actual fare
Payment->>Razorpay: create/capture
Razorpay-->>Payment: signed callback
Payment->>Ledger: idempotent entry
Payment->>Kafka: PaymentSucceeded/Failed
Kafka->>Ride: update payment state
```

## Cancellation
```mermaid
sequenceDiagram
Passenger->>Gateway: cancel
Gateway->>Ride: validate state/actor
Ride->>Pricing: cancellation fee
Ride->>Kafka: RideCancelled
Kafka->>Payment: collect/refund if applicable
Kafka->>Notification: notify parties
```

## Driver onboarding
```mermaid
sequenceDiagram
Driver->>Gateway: register
Gateway->>DriverVehicle: create pending
Driver->>Gateway: document metadata
DriverVehicle->>ObjectStore: private object
Admin->>Gateway: approve/reject
Gateway->>DriverVehicle: audit decision
DriverVehicle->>Kafka: DriverApproved/Rejected
```

## Failure and recovery
```mermaid
flowchart TD
Call[Service/provider call]-->T{timeout/error?}
T--No-->OK[commit + event]
T--Yes-->Retry[bounded retry]
Retry-->CB{circuit open?}
CB--No-->Call
CB--Yes-->Degrade[explicit degraded state/fallback]
Degrade-->Alert[metric, trace, alert]
Event[Kafka failure]-->Outbox[durable outbox retry]
RedisFail[Redis failure]-->DBFallback[bounded PostGIS fallback]
```
Failures are observable, bounded, and never silently converted into successful business outcomes.
