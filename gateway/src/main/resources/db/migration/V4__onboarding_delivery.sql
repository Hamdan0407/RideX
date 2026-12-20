alter table onboarding_outbox add column status varchar(16) not null default 'PENDING';
alter table onboarding_outbox add column next_attempt_at timestamp with time zone;
alter table onboarding_outbox add column claimed_until timestamp with time zone;
alter table onboarding_outbox add column claim_owner uuid;
create table onboarding_inbox (event_id uuid primary key, consumed_at timestamp with time zone not null);
create index onboarding_delivery_idx on onboarding_outbox(status,next_attempt_at,claimed_until);
