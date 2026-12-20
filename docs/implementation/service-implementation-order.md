# Service Implementation Order

1. API Gateway — public boundary, routing, limits, correlation.
2. Identity/Auth — tokens and roles required by every protected service.
3. User/Passenger — profile ownership.
4. Driver+Vehicle — onboarding and verification; consolidated for MVP.
5. Pricing — fare contract needed by ride creation.
6. Ride — authoritative lifecycle and outbox.
7. Location — positions and availability; PostGIS authority/Redis derived index.
8. Matching — depends on ride and location; locks prevent duplicates.
9. Payment+Ledger — depends on final ride/fare; consolidated for MVP.
10. Notification — consumes durable events.
11. Rating — depends on completed ride.
12. Support — depends on ride timeline and identity.
13. Admin/Operations — depends on verification, ride, finance, support.
14. Audit capabilities — foundation first, with domain audit integrations throughout.

Gateway, identity contracts, pricing, notification adapters, mobile design system, and test harnesses can develop in parallel. Ride before matching, final fare before financial capture, and protected operations before admin screens are sequential constraints.
