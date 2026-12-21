create table notification_device_audit (
 id uuid primary key,
 user_id uuid not null,
 action varchar(20) not null check (action in ('REGISTERED','REVOKED')),
 correlation_id varchar(100) not null,
 created_at timestamp with time zone not null
);
create index notification_device_audit_user_idx on notification_device_audit(user_id,created_at);
