# RideX Phase 2 Product Scope

## Vision and objectives
Provide safe, reliable on-demand rides in Chennai through Flutter mobile experiences for passengers and drivers, with auditable operations. MVP objectives are ride completion, driver supply, payment correctness, and operational visibility.

## Users and boundaries
Users are passengers, drivers, admins, and support agents. MVP includes Bike, Mini, and Sedan; registration/login; manual driver verification; pickup/destination; fare estimates; matching; acceptance/cancellation; live tracking; cash/Razorpay-ready online payment; history; ratings; push; admin and support operations. Excluded: scheduled/multi-stop rides, tips, subscriptions, corporate accounts, pooling, promotions/loyalty, international markets, automated identity verification.

## Success metrics
Ride request p95 <1s excluding providers; read p95 <500ms; active-trip updates <2s; 100 concurrent active rides; 500 requests/min load baseline; 99.9% initial availability; matching success/time, completion rate, payment success, cancellation rate, support resolution, and crash-free mobile sessions.

## Assumptions, dependencies, risks, roadmap
Initial market is Chennai, INR, English, India jurisdiction. Google Maps, Razorpay, FCM, PostgreSQL/PostGIS, Redis, Kafka, and Spring Boot are design candidates. Provider contracts, Indian legal/privacy review, and capacity must be validated pre-launch. Risks include provider outage, fraud, location quality, supply imbalance, financial reconciliation, and privacy retention conflicts. Post-MVP: SMS/OTP implementation, other Indian cities, scheduled rides, promotions, and pooling.

## Phase 2 approval boundary
This is a design baseline, not implementation approval. Phase 3 requires explicit Phase 2 approval.
