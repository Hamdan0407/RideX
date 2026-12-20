# Testing Strategy

| Type | Purpose/tool/stage | Evidence/pass criteria/owner |
|---|---|---|
| Unit/service/controller | business and validation; JUnit/Mockito, Flutter test; PR | deterministic green, coverage threshold set per service; developer |
| Repository/database | queries, migrations, constraints; Testcontainers PostgreSQL/PostGIS; service gate | repeatable data and rollback; backend |
| Kafka/contract | schemas, compatibility, duplicate handling; Testcontainers/contract runner | producer/consumer compatible; QA |
| WebSocket | auth, reconnect, sequence, latency; integration harness | authorized delivery and <2s normal; QA |
| Security | SAST, dependency/secrets, DAST, IDOR/RBAC/upload/replay/rate limits; PR/release | no critical/high; security |
| Mobile widget/integration | screens, state, permissions, offline/error; Flutter test/integration_test | acceptance flows green; mobile |
| E2E/regression | passenger/driver/payment/cancel/support journeys; QA environment | all P0 journeys pass; QA/product |
| Load/stress/spike/soak | capacity and stability; k6/Gatling; readiness | approved targets and no data loss; SRE |
| Failure injection | provider/Kafka/Redis/DB/WebSocket outages; staging | documented recovery and alert; SRE |
| Backup/restore | recoverability; staging drill | RTO/RPO evidence and integrity check; SRE |

Every report includes commit/build, environment, data version, timestamp, pass/fail, defects, and owner.
