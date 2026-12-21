alter table finance_payments add column commission_basis_points integer;
alter table finance_payments add constraint finance_commission_snapshot_ck check (commission_basis_points between 0 and 10000);
create table finance_commission_rule_audit (
 id uuid primary key,
 category varchar(16) not null,
 previous_basis_points integer,
 next_basis_points integer not null,
 actor_id uuid not null,
 reason varchar(500) not null,
 correlation_id varchar(100) not null,
 version bigint not null,
 created_at timestamp with time zone not null
);
create index finance_commission_audit_category_idx on finance_commission_rule_audit(category,created_at);
