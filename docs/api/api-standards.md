# API Standards

All APIs use `/api/v1`, JSON, UTC ISO-8601 timestamps, UUIDs, `Authorization: Bearer`, `X-Correlation-Id`, and `Idempotency-Key` for commands. Errors use `{code,message,details,correlationId}`. Validate ownership and role server-side. List APIs use `page,size,sort` with bounded size. Default limits: reads 100/min/user, commands 30/min/user, location updates 10/sec/driver. Mutations require audit records where they affect identity, rides, money, or operations.
