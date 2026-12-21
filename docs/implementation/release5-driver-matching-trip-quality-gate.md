# Release 5 — Driver Matching and Trip quality gate

**Status: PASSED**

**Phase completion: 100%**

**Quality gate: Passed**

**Recommendation: Release 5 is ready for manual PR review. Release 6 requires separate authorization.**

## Baseline and scope

Release 5 starts from approved Release 4 on `main` at `f17f8a9`. This increment adds driver presence and location, PostGIS and Redis GEO, matching and expiring offers, atomic assignment, ride arrival/start/completion/cancellation, current-trip tracking and pinned-version final fare, WebSocket/STOMP updates, versioned REST commands, and signed outbox events. It does not add Release 6 payments, notifications, or ratings.

## Environment and implementation evidence

Docker Engine 29.10.2 and Compose v5.8.1 run from `C:\Users\Hamdaan\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe`. Compose starts PostgreSQL 17.5/PostGIS, Redis, and Kafka with local-only credentials, named volumes, and health checks; all three services were reported healthy. The earlier user-supplied CLI path had one extra `Docker` directory. Local commands and test variables are documented in `release5-local-development.md`.

Flyway V11 adds matching, availability, offers, assignment, and ride state columns. Java migration V12 adds PostGIS geography and a GiST index on PostgreSQL while remaining a no-op on H2. V13 adds aggregate trip tracking metadata. The real PostgreSQL upgrade test migrates an isolated Release 4 schema from V10 through V13. Existing V1–V10 migrations were not changed.

The Ride and Driver transactional outboxes publish only after commit and mark PUBLISHED after Kafka acknowledgement. Existing bounded retry, failed-event/DLQ, and event-ID inbox paths are reused for the new v1 events. Matching and assignment lock PostgreSQL rows; candidate selection checks authoritative approval, vehicle, presence and freshness data, and pending-offer reservations. Redis GEO is a rebuildable index. The passenger assigned-driver API returns only the assigned ID and vehicle category; tracking and WebSocket subscriptions enforce ownership. Passenger cancellation after assignment records the configured fee; the 2,500-paise test fixture is not an approved launch rate.

## Final validation

From `gateway`, `mvn -B verify` ran on Java 21 with the Compose PostgreSQL/PostGIS, Redis, and Kafka test variables, without `-DskipTests`. It finished **BUILD SUCCESS** at **2026-12-21 12:52:48 +05:30**, in 06:39, with **103 tests, zero failures, zero errors, three skips**. The skips are the older process-harness `PostgresRestartTests` (one) and `StandaloneKafkaRestartTests` (two); all Release 5 tests ran. The exact per-class Maven summary and load observation are recorded in [release5-verify-evidence.txt](release5-verify-evidence.txt).

| Gate area | Passing evidence |
|---|---|
| PostgreSQL/PostGIS and Flyway | `Release5PostgisRedisTests`: 6 passed, including isolated V10→V13 migration, real point storage, two matching/assignment concurrency tests, and recovery after Redis index loss |
| Redis, matching and ride lifecycle | `Release5MatchingFlowTests`: 3 passed; online/location→request→search→offer→accept→arrive→start→location→complete, rejection/expiry, cancellation fee and driver reason |
| Kafka, outbox and inbox | `Release5KafkaDeliveryTests`: 1 passed against real Kafka/PostgreSQL; `Release5EventContractTests`: 2 passed; Release 3/4 reliability, retry, failed-event/DLQ, transaction and inbox tests also passed in this run |
| HTTP and security | `Release5ApiRideFlowTests`: 1 passed; `Release5ApiSecurityTests`: 3 passed; `Release5DriverPresenceTests`: 3 passed. These cover ownership/IDOR, role matrix, validation/errors, version conflicts, persisted idempotency, health and metrics |
| WebSocket and failure handling | `Release5WebSocketTests`: 2 passed for committed update delivery and unrelated-passenger denial; `Release5RedisFailureTests`: 1 passed for transaction/outbox rollback on cache failure |
| Local load smoke | The PostgreSQL/Redis class completed 100 location updates, 100 distinct matching offers, and 500 Redis GEO searches in **39,669 ms** without lost or duplicate pending offers |

Docker Compose reported PostgreSQL/PostGIS, Redis and Kafka healthy before and after validation. The Release 5 API and event contract addenda, architecture and database ownership notes, local instructions, and requirements traceability matrix are updated. A manual source review found no Release 6 feature code, raw document exposure, runtime JWT/event secret defaults, or production credentials in the Release 5 changes. Earlier failed focused runs were fixed and are not used as passing evidence.

## Pre-launch validation

Route-provider limits and validation, actual-distance accuracy, approved Chennai launch fares and cancellation fee, privacy/legal review, and production capacity remain pre-launch validation items under the approved planning documents. The local load smoke is correctness evidence for this increment; it is not a production capacity certification. No Release 6 implementation has started.
