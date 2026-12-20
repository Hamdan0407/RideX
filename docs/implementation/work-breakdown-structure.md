# Work Breakdown Structure

| ID | Work item | Owner | Priority/estimate | Dependencies | Requirements/acceptance |
|---|---|---|---|---|---|
| REL-001 | Foundation release | Tech lead | P0 / 2 sprints | Phase 2 | reproducible baseline |
| EPIC-001 | Platform foundation | Platform | P0 / 8 pts | REL-001 | health, errors, correlation |
| FEAT-001 | Gateway conventions | Backend | P0 / 5 pts | EPIC-001 | `/api/v1`, auth, limits |
| STORY-001 | Correlated request | Developer | P0 / 3 pts | FEAT-001 | correlation in response/log |
| TASK-001 | Add request contract tests | Developer | P0 / 2 pts | STORY-001 | tests pass in PR |
| TEST-001 | Foundation integration suite | QA | P0 / 3 pts | TASK-001 | report published |
| REL-002 | Identity/onboarding | Product team | P0 / 3 sprints | REL-001 | FR-001–004,026 |
| EPIC-002 | Identity and access | IAM | P0 / 13 pts | REL-002 | tokens/RBAC tested |
| FEAT-002 | Registration/login | IAM | P0 / 8 pts | EPIC-002 | auth acceptance |
| STORY-002 | Passenger login | Backend/mobile | P0 / 5 pts | FEAT-002 | valid session and errors |
| REL-003 | Ride core | Ride team | P0 / 4 sprints | REL-002 | FR-010–016,027–029 |
| EPIC-003 | Pricing and ride | Ride team | P0 / 21 pts | REL-002 | state/fare evidence |
| FEAT-003 | Ride state machine | Ride team | P0 / 13 pts | EPIC-003 | invalid transitions rejected |
| STORY-003 | Request ride | Full-stack | P0 / 8 pts | FEAT-003 | REQUESTED + event |
| REL-004 | Matching/trip | Mobility team | P0 / 4 sprints | REL-003 | FR-012,015 |
| EPIC-004 | Matching and tracking | Mobility | P0 / 21 pts | REL-004 | concurrency/latency |
| REL-005 | Finance/ops | Finance/Ops | P0 / 4 sprints | REL-004 | FR-020–025,029 |
| EPIC-005 | Payment and operations | Finance/Ops | P0 / 21 pts | REL-005 | ledger/reconciliation |
| REL-006 | Hardening/release | SRE/QA | P0 / 3 sprints | REL-005 | NFR-001–010 |

All work items require PR review, tests, documentation, traceability, and Definition of Done. Estimates are planning estimates and must be re-estimated after Sprint 1.
