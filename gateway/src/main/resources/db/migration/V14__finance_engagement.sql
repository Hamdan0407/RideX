create table finance_commission_rules (
 category varchar(16) primary key,
 basis_points integer not null check (basis_points between 0 and 10000),
 version bigint not null default 0,
 updated_at timestamp with time zone not null
);

create table finance_payments (
 id uuid primary key,
 ride_id uuid not null unique references rides(id),
 passenger_id uuid not null,
 method varchar(16) not null check (method in ('CASH','RAZORPAY')),
 status varchar(24) not null check (status in ('PENDING','AUTHORIZED','CAPTURED','FAILED','REFUNDED')),
 amount_paise bigint not null check (amount_paise >= 0),
 currency varchar(3) not null default 'INR' check (currency = 'INR'),
 provider_order_id varchar(100) unique,
 provider_payment_id varchar(100) unique,
 order_attempts integer not null default 0,
 order_next_attempt_at timestamp with time zone,
 order_last_error varchar(100),
 order_claim_owner uuid,
 order_claimed_until timestamp with time zone,
 version bigint not null default 0,
 created_at timestamp with time zone not null,
 updated_at timestamp with time zone not null
);
create index finance_payments_passenger_idx on finance_payments(passenger_id,created_at);

create table finance_refunds (
 id uuid primary key,
 payment_id uuid not null references finance_payments(id),
 amount_paise bigint not null check (amount_paise > 0),
 reason varchar(500) not null,
 status varchar(24) not null check (status in ('PENDING','COMPLETED','FAILED')),
 actor_id uuid not null,
 provider_refund_id varchar(100) unique,
 settlement_reference varchar(100),
 attempt_count integer not null default 0,
 next_attempt_at timestamp with time zone,
 last_error varchar(100),
 claim_owner uuid,
 claimed_until timestamp with time zone,
 created_at timestamp with time zone not null,
 updated_at timestamp with time zone not null
);
create index finance_refunds_payment_idx on finance_refunds(payment_id);

create table finance_ledger_entries (
 id uuid primary key,
 transaction_id uuid not null,
 payment_id uuid not null references finance_payments(id),
 entry_type varchar(24) not null,
 account varchar(32) not null,
 side varchar(6) not null check (side in ('DEBIT','CREDIT')),
 amount_paise bigint not null check (amount_paise > 0),
 created_at timestamp with time zone not null,
 unique(transaction_id,account,side)
);
create index finance_ledger_payment_idx on finance_ledger_entries(payment_id,created_at);

create table finance_payouts (
 id uuid primary key,
 payment_id uuid not null unique references finance_payments(id),
 driver_id uuid not null,
 amount_paise bigint not null check (amount_paise >= 0),
 status varchar(24) not null check (status in ('PENDING','PAID','FAILED')),
 provider_reference varchar(100),
 created_at timestamp with time zone not null,
 updated_at timestamp with time zone not null
);

create table release6_outbox (
 id uuid primary key,
 event_id uuid not null unique,
 event_type varchar(80) not null,
 topic varchar(100) not null,
 aggregate_id uuid not null,
 partition_key varchar(100) not null,
 payload varchar(8000) not null,
 status varchar(16) not null default 'PENDING',
 retry_count integer not null default 0,
 next_attempt_at timestamp with time zone,
 claim_owner uuid,
 claimed_until timestamp with time zone,
 last_error varchar(100),
 created_at timestamp with time zone not null,
 published_at timestamp with time zone
);
create index release6_outbox_pending_idx on release6_outbox(status,next_attempt_at,created_at);
create table release6_event_inbox (event_id uuid primary key,consumed_at timestamp with time zone not null);
create table release6_event_receipts (event_id uuid primary key,event_type varchar(80) not null,received_at timestamp with time zone not null);

create table release6_command_idempotency (
 actor_id uuid not null,
 idempotency_key varchar(100) not null,
 command_hash varchar(64) not null,
 response_json varchar(8000),
 created_at timestamp with time zone not null,
 primary key(actor_id,idempotency_key)
);

create table finance_webhook_inbox (
 provider_event_id varchar(100) primary key,
 payment_id uuid not null references finance_payments(id),
 received_at timestamp with time zone not null
);

create table finance_audit (
 id uuid primary key,
 payment_id uuid,
 actor_id uuid,
 action varchar(40) not null,
 previous_status varchar(24),
 next_status varchar(24),
 correlation_id varchar(100) not null,
 created_at timestamp with time zone not null
);

create table ride_ratings (
 id uuid primary key,
 ride_id uuid not null references rides(id),
 actor_id uuid not null,
 actor_role varchar(16) not null check (actor_role in ('PASSENGER','DRIVER')),
 score integer not null check (score between 1 and 5),
 comment varchar(1000),
 created_at timestamp with time zone not null,
 unique(ride_id,actor_role)
);

create table notifications (
 id uuid primary key,
 recipient_id uuid not null,
 event_id uuid not null,
 type varchar(40) not null,
 channel varchar(8) not null default 'FCM' check (channel='FCM'),
 status varchar(24) not null check (status in ('PENDING','SENT','FAILED')),
 attempt_count integer not null default 0,
 next_attempt_at timestamp with time zone,
 last_error varchar(100),
 claim_owner uuid,
 claimed_until timestamp with time zone,
 created_at timestamp with time zone not null,
 updated_at timestamp with time zone not null
);
create index notifications_recipient_idx on notifications(recipient_id,created_at);
create unique index notifications_event_recipient_idx on notifications(event_id,recipient_id);
create table notification_devices (
 id uuid primary key,
 user_id uuid not null,
 token_hash varchar(64) not null unique,
 token_ciphertext varchar(1000) not null,
 created_at timestamp with time zone not null,
 revoked_at timestamp with time zone
);
create index notification_devices_user_idx on notification_devices(user_id,revoked_at);
create table notification_event_inbox (event_id uuid primary key,consumed_at timestamp with time zone not null);
