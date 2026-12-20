# Failure and Recovery Matrix

| Failure | Detection | Recovery |
|---|---|---|
| Maps outage | timeout/error rate | circuit breaker, cached estimate marker, retry |
| Razorpay outage/callback loss | callback/reconciliation lag | retry, reconciliation, PAYMENT_PENDING |
| Kafka unavailable | producer errors/lag | outbox retry, alert, no silent loss |
| Redis unavailable | health/lock errors | DB fallback, reduced matching, alert |
| DB unavailable | readiness/error rate | failover/restore, replay safe outbox |
| WebSocket loss | disconnect/heartbeat | reconnect with sequence, push fallback |
| duplicate command/event | idempotency store | return prior result/no duplicate side effect |
