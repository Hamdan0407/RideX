# Release 5 matching, location, and real-time design

**Status:** Implemented; Release 5 quality gate PASSED. Launch validation items are recorded in the gate report.

## Authority and recovery

Driver approval, vehicle approval, availability, current location, offers, ride state and assignments are authoritative in PostgreSQL. V11 adds the portable schema and V12 enables PostGIS geography and a GiST index on PostgreSQL. Redis GEO at `ridex:drivers:geo:v1` is a derived nearby index; a missing Redis entry may delay matching but cannot authorize an ineligible driver. The scheduled presence job marks ONLINE records STALE when their location is older than 60 seconds, removes unavailable members, and repopulates fresh approved ONLINE members after restart. Location updates are throttled to two seconds and reject observations older than 60 seconds or more than five seconds in the future. Detailed position history is not stored; only current position and timestamps are retained.

## Matching and concurrency

The search radius is 5 km. Redis supplies up to 100 candidates sorted by distance; PostgreSQL rechecks approval, ONLINE state, location freshness, approved vehicle category, and prior offers. A pending offer expires after 20 seconds. The worker polls up to 500 REQUESTED or SEARCHING_DRIVER rides each second and skips rides with a nonexpired pending offer, so those rides do not crowd out new requests. It holds a PostgreSQL ride row lock while advancing; it also locks the candidate's availability row and excludes any pending offer for that driver until the earlier ride processes its expiry. Acceptance locks the ride and driver availability rows and changes both in one transaction. A driver in BUSY, SUSPENDED, STALE, or OFFLINE state is ineligible. PostgreSQL is the assignment authority, so a Redis failure cannot create a double assignment. The maximum matching attempt count is 20; no available candidate cancels the ride with `NO_DRIVER_FOUND`. Retry/restart behavior relies on persisted ride and offer status. Capacity validation remains necessary for launch.

## WebSocket/STOMP

Clients connect at `/ws` and send a Bearer JWT in the STOMP CONNECT `Authorization` header. The inbound channel rejects unauthenticated CONNECT, client SEND frames, and subscriptions outside the authenticated user's scope. PASSENGER may subscribe to `/topic/rides/{rideId}` only for an owned ride. DRIVER may subscribe to an assigned ride topic and to `/queue/drivers/{driverId}/offers` only for their own driver ID. After commit, the server emits status and offer updates; current driver coordinates are broadcast only to an active ride topic. A reconnecting client retrieves the current state through the owned ride or offer API. `Release5WebSocketTests` verifies committed delivery and an unrelated passenger's denial.

## Local environment

See [Release 5 local development](../implementation/release5-local-development.md). The Compose dependencies use local-only credentials and persistent volumes. Production secret management, TLS/ACLs, provider validation, location privacy review, and capacity testing remain separate deployment gates.
