create table finance_payment_attempts (
 id uuid primary key,
 payment_id uuid not null references finance_payments(id),
 provider_order_id varchar(100) unique,
 provider_payment_id varchar(100) unique,
 status varchar(20) not null check (status in ('PENDING','AUTHORIZED','CAPTURED','FAILED')),
 created_at timestamp with time zone not null,
 updated_at timestamp with time zone not null
);
create index finance_payment_attempts_payment_idx on finance_payment_attempts(payment_id,created_at);
alter table finance_payments add column current_attempt_id uuid;
insert into finance_payment_attempts(id,payment_id,provider_order_id,provider_payment_id,status,created_at,updated_at)
select id,id,provider_order_id,provider_payment_id,case when status in ('PENDING','AUTHORIZED','CAPTURED','FAILED') then status else 'CAPTURED' end,created_at,updated_at
from finance_payments where method='RAZORPAY';
update finance_payments set current_attempt_id=id where method='RAZORPAY';
create table finance_reconciliation_alerts (
 id uuid primary key,
 payment_id uuid not null references finance_payments(id),
 provider_event_id varchar(100) not null unique,
 alert_type varchar(40) not null,
 created_at timestamp with time zone not null
);
