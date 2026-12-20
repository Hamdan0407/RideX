# Dependency Graph

```mermaid
flow LR
Foundation-->Identity
Identity-->Onboarding
Onboarding-->VehicleVerification
VehicleVerification-->Pricing
Pricing-->Ride
Ride-->Availability
Availability-->Matching
Matching-->Tracking
Tracking-->Completion
Completion-->PaymentsLedger
PaymentsLedger-->Notifications
Completion-->Ratings
Ride-->Operations
All-->SecurityObservability
SecurityObservability-->E2E
E2E-->Performance
Performance-->Release
```

Identity, pricing, notification, rating, and test tooling can proceed in parallel after their contracts; ride, matching, payment, and release gates remain sequential where state or money ownership depends on earlier work.
