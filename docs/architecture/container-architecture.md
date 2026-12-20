# Container Architecture

```mermaid
flowchart TB
 App[Flutter mobile] --> GW[API Gateway]
 GW --> IAM[Identity]
 GW --> Core[Passenger / Driver / Vehicle / Ride]
 Core --> P[Pricing]
 Core --> Match[Matching]
 Core --> Loc[Location]
 Core --> Pay[Payment]
 Pay --> Ledger[Wallet/Ledger]
 Core --> Rate[Rating]
 Core --> Notif[Notification]
 Core --> Ops[Admin/Support]
 Core <--> K[(Kafka)]
 Match <--> Redis[(Redis GEO)]
 Core --> DB[(PostgreSQL/PostGIS per service)]
```
