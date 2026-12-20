# Event Standards

Events are versioned CloudEvents-like JSON envelopes: `eventId`, `eventType`, `eventVersion`, `occurredAt`, `producer`, `correlationId`, `causationId`, `aggregateId`, `partitionKey`, and `data`. Topics use `ridex.<domain>.v1`; partition by aggregate ID. Consumers are idempotent using event ID and aggregate/version. Retry with backoff, then `*.dlq.v1`; PII is minimized and encrypted/retained per policy.
