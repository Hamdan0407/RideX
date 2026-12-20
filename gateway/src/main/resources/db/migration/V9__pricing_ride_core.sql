create table pricing_rules (
 id uuid primary key,
 category varchar(12) not null,
 pricing_version varchar(40) not null,
 base_paise bigint not null check (base_paise>=0),
 distance_paise_per_km bigint not null check (distance_paise_per_km>=0),
 time_paise_per_minute bigint not null check (time_paise_per_minute>=0),
 booking_paise bigint not null check (booking_paise>=0),
 tax_basis_points int not null check (tax_basis_points between 0 and 10000),
 surge_basis_points int not null check (surge_basis_points between 10000 and 30000),
 waiting_paise bigint not null default 0 check (waiting_paise>=0),
 discount_paise bigint not null default 0 check (discount_paise>=0),
 created_at timestamp with time zone not null,
 created_by uuid,
 unique(category,pricing_version),
 constraint pricing_category_ck check (category in ('BIKE','MINI','SEDAN'))
);
create table active_pricing_rules (
 category varchar(12) primary key,
 rule_id uuid not null unique references pricing_rules(id)
);
create table pricing_rule_activations (
 id uuid primary key, category varchar(12) not null,
 previous_rule_id uuid, activated_rule_id uuid not null references pricing_rules(id),
 actor_id uuid not null, reason varchar(500) not null,
 correlation_id varchar(100) not null,
 activated_at timestamp with time zone not null
);
create index pricing_activation_category_idx on pricing_rule_activations(category,activated_at);
create table fare_estimates (
 id uuid primary key, passenger_id uuid not null, category varchar(12) not null,
 pickup_latitude decimal(9,6) not null, pickup_longitude decimal(9,6) not null,
 destination_latitude decimal(9,6) not null, destination_longitude decimal(9,6) not null,
 distance_meters bigint not null, duration_seconds bigint not null,
 total_paise bigint not null, currency varchar(3) not null,
 pricing_version varchar(40) not null, breakdown_json varchar(4000) not null,
 expires_at timestamp with time zone not null, created_at timestamp with time zone not null,
 constraint estimate_category_ck check(category in ('BIKE','MINI','SEDAN')),
 constraint estimate_currency_ck check(currency='INR'),
 constraint estimate_amount_ck check(distance_meters>=0 and duration_seconds>=0 and total_paise>=0)
);
create index fare_estimates_passenger_idx on fare_estimates(passenger_id,created_at);
create table rides (
 id uuid primary key, passenger_id uuid not null, estimate_id uuid not null unique,
 category varchar(12) not null, pickup_latitude decimal(9,6) not null, pickup_longitude decimal(9,6) not null,
 destination_latitude decimal(9,6) not null, destination_longitude decimal(9,6) not null,
 estimated_distance_meters bigint not null, estimated_duration_seconds bigint not null,
 estimated_total_paise bigint not null, currency varchar(3) not null, pricing_version varchar(40) not null,
 estimate_breakdown_json varchar(4000) not null, estimate_expires_at timestamp with time zone not null,
 status varchar(32) not null, cancellation_actor varchar(20), cancellation_reason varchar(500),
 cancellation_fee_paise bigint not null default 0, cancelled_at timestamp with time zone,
 created_at timestamp with time zone not null, updated_at timestamp with time zone not null,
 version bigint not null default 0, correlation_id varchar(100),
 constraint ride_category_ck check(category in ('BIKE','MINI','SEDAN')),
 constraint ride_currency_ck check(currency='INR'),
 constraint ride_status_ck check(status in ('REQUESTED','SEARCHING_DRIVER','CANCELLED_BY_PASSENGER','CANCELLED_BY_SYSTEM','FAILED')),
 constraint ride_amount_ck check(estimated_total_paise>=0 and cancellation_fee_paise>=0)
);
create index rides_passenger_created_idx on rides(passenger_id,created_at,id);
create index rides_status_created_idx on rides(status,created_at,id);
create table ride_audit_events (
 id uuid primary key, ride_id uuid not null references rides(id), actor_id uuid,
 action varchar(80) not null, from_status varchar(32), to_status varchar(32),
 reason varchar(500), correlation_id varchar(100), created_at timestamp with time zone not null
);
create index ride_audit_ride_idx on ride_audit_events(ride_id,created_at);
create table ride_outbox (
 id uuid primary key, event_id uuid not null unique, event_type varchar(120) not null,
 topic varchar(200) not null, aggregate_id uuid not null, partition_key varchar(120) not null,
 payload varchar(8000) not null, status varchar(16) not null default 'PENDING',
 retry_count int not null default 0, next_attempt_at timestamp with time zone,
 claim_owner uuid, claimed_until timestamp with time zone, last_error varchar(1000),
 created_at timestamp with time zone not null, published_at timestamp with time zone
);
create index ride_outbox_pending_idx on ride_outbox(status,next_attempt_at,created_at);
create table ride_event_inbox (event_id uuid primary key, consumed_at timestamp with time zone not null);
create table ride_event_receipts (event_id uuid primary key, event_type varchar(120) not null,
 correlation_id varchar(100) not null, received_at timestamp with time zone not null);
create table ride_command_idempotency (
 passenger_id uuid not null, idempotency_key varchar(100) not null,
 command_hash varchar(64) not null, response_json varchar(8000),
 created_at timestamp with time zone not null,
 primary key(passenger_id,idempotency_key)
);
