# ADR-003 Provider and Security Abstractions

**Status:** Proposed  
**Decision:** Abstract Google Maps, Razorpay, FCM, object storage, and future OTP; use short-lived JWTs, rotated refresh tokens, RBAC, TLS, managed secrets, and immutable audit.  
**Alternatives:** provider SDKs in business logic, long-lived tokens, shared credentials.  
**Consequences:** replaceable providers and reduced blast radius; adapter and reconciliation work.  
**Traceability:** FR-001/020/022/025/030, NFR-004/005/007.
