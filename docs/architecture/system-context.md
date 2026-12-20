# System Context

```mermaid
flowchart LR
 P[Passenger Flutter app] --> G[API Gateway]
 D[Driver Flutter app] --> G
 G --> S[RideX Spring Boot services]
 S --> M[Google Maps abstraction]
 S --> R[Razorpay abstraction]
 S --> F[Firebase Cloud Messaging]
 A[Admin/Support] --> G
```

The gateway is the sole public backend entry point. Services own their data and communicate through versioned REST, Kafka events, and authenticated WebSocket channels.
