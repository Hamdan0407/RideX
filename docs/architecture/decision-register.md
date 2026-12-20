# Architecture Decision Register

| Decision | Status | Impact | Owner | Action/phase | Blocking |
|---|---|---|---|---|---|
| Provider contracts/quotas | Pre-launch validation | cost/reliability | Product + Platform | confirm before launch | No |
| India legal/privacy | Pre-launch validation | retention/incident obligations | Legal | review before launch | No |
| Production capacity | Pre-launch validation | sizing/SLO | SRE | load test before launch | No |
| Google Maps pricing/limits | Pre-launch validation | cost | Product | vendor validation | No |
| Razorpay settlement/refunds | Pre-implementation validation | ledger/payout design | Finance | confirm before finance build | No |
| SMS provider | Assumption | OTP availability | Product | select post-MVP | No |
| Hosting platform | Assumption | deployment details | Platform | select in Phase 3 planning | No |
| Object storage | Assumption | document security | Platform/Security | select before onboarding build | No |
| DR targets | Pre-launch validation | recovery posture | SRE | approve RTO/RPO | No |
| API/event v1 schemas | Resolved | compatibility | Architecture | preserve additive evolution | No |
| Location frequency | Assumption | cost/UX | Product/SRE | validate in load test | No |
| WebSocket scaling | Resolved design | fanout capacity | SRE | validate in load test | No |
| Data residency | Pre-launch validation | compliance | Legal/Platform | confirm for India | No |
