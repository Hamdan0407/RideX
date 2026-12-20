# Threat Model

| Threat | Control |
|---|---|
| Account takeover/replay | Argon2id, short JWT, refresh rotation, MFA-ready risk controls, idempotency |
| IDOR/privilege escalation | server ownership checks, RBAC, deny-by-default, audit |
| Fake driver/location spoofing | manual documents, anomaly metrics, admin review, location freshness |
| Payment fraud/duplicate callbacks | Razorpay signature validation, idempotency, ledger reconciliation |
| Malicious uploads/data leakage | scanning, private storage, encryption, least privilege, redaction |
| DoS | gateway quotas, bulkheads, circuit breakers, autoscaling |
