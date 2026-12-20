# API Catalog

| API | Method/path | Role | Success |
|---|---|---|---|
| Register/login/refresh | POST `/api/v1/auth/{register|login|refresh}` | public/auth | 201/200 |
| Passenger profile | GET/PATCH `/api/v1/passengers/me` | passenger | 200 |
| Driver registration/docs/vehicle | POST `/api/v1/drivers`, `/drivers/me/documents`, `/drivers/me/vehicles` | driver | 201 |
| Driver availability | PUT `/api/v1/drivers/me/availability` | driver | 200 |
| Fare estimate | POST `/api/v1/fares/estimates` | passenger | 200 |
| Ride create/status/cancel | POST/GET/POST `/api/v1/rides`, `/rides/{id}`, `/rides/{id}/cancel` | passenger | 201/200 |
| Offer decision/start/complete | POST `/api/v1/rides/{id}/accept|reject|start|complete` | driver | 200 |
| Location update | POST `/api/v1/rides/{id}/locations` | driver | 202 |
| Payment/callback/refund | POST `/api/v1/payments`, `/payments/callbacks/razorpay`, `/payments/{id}/refunds` | passenger/provider/admin | 201/200 |
| Rating | POST `/api/v1/rides/{id}/ratings` | passenger/driver | 201 |
| Notifications | GET `/api/v1/notifications` | authenticated | 200 |
| Support/admin | POST `/api/v1/support/cases`, POST `/api/v1/admin/drivers/{id}/verification` | support/admin | 201/200 |

Validation, ownership, idempotency, errors, pagination, rate limits, and audit rules follow `api-standards.md`; detailed OpenAPI contracts are a Phase 3 deliverable after design approval.
