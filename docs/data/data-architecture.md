# Data Architecture

Each service owns a PostgreSQL schema/database; UUID primary keys, service-local foreign keys, `created_at/updated_at`, actor and correlation audit fields, optimistic version where concurrent, and migrations are backward-compatible expand/contract. PostGIS supports authoritative geographic data; Redis GEO is a derived low-latency matching index. Kafka/outbox is used for durable integration. Important sources of truth: Ride owns ride state; Driver owns verification/status; Pricing owns fare versions; Payment/Ledger owns money; Audit owns immutable audit events.
