# Release Plan

| Release | Objective | Included | Dependencies | Exit criteria |
|---|---|---|---|---|
| R0 Foundation | Establish approved contracts and platform conventions | ADRs, standards, observability/security baseline | Phase 2 approval | Design review passed |
| R1 Identity | Passenger identity and profiles | Registration, login, refresh, passenger profile | R0 | API/security tests specified |
| R2 Driver onboarding | Verify drivers and vehicles | Registration, documents, manual approval, vehicle | R1, object storage | Audit and approval flows accepted |
| R3 Request/pricing | Create reliable requests | Fare estimate, ride creation, pricing | R1, R2 | Pricing/state contract accepted |
| R4 Matching | Assign eligible drivers | Availability, offers, accept/reject | R3, Redis | Concurrency and no-duplicate rules accepted |
| R5 Trip execution | Complete rides live | Tracking, state transitions, start/complete/cancel | R4, WebSocket | E2E trip state evidence |
| R6 Finance/engagement | Close the customer loop | Cash/Razorpay, ledger, ratings, notifications | R5 | Reconciliation and callback contracts accepted |
| R7 Operations | Operate safely | Admin, support, timelines, audit | R1-R6 | RBAC and support evidence accepted |
| R8 Readiness | Validate production readiness | Security, load, resilience, UAT, deployment plan | R0-R7 | All quality gates and rollback evidence |

Every release excludes later-roadmap features and exits only after unit, integration, contract, security, performance, and regression evidence appropriate to its scope.
