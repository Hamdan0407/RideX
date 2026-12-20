# MVP User Stories

| ID | Story | Acceptance criteria | Priority/dependency |
|---|---|---|---|
| US-001 | As a passenger, I register and log in | Valid credentials issue role-scoped tokens; invalid input is rejected | P0/R1 |
| US-002 | As a driver, I submit verification documents | Required six document types are recorded; admin decision is audited | P0/R2 |
| US-003 | As a passenger, I request a ride | Valid pickup/destination/category creates REQUESTED ride and estimate | P0/R3 |
| US-004 | As the system, I match a driver | Eligible driver receives expiring offer; no duplicate assignment | P0/R4 |
| US-005 | As a driver, I accept or reject an offer | Only offered driver can act; stale/duplicate actions are idempotent | P0/R4 |
| US-006 | As both parties, I track a trip | Authenticated updates arrive within 2s under normal load | P0/R5 |
| US-007 | As a passenger, I pay and rate | Cash/online status is auditable; one rating per party | P0/R6 |
| US-008 | As support, I inspect a ride | Timeline is immutable and access is authorized | P0/R7 |
