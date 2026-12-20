create table users (
  id uuid primary key,
  email varchar(320), phone varchar(32), password_hash varchar(255) not null,
  role varchar(20) not null, display_name varchar(120), status varchar(20) not null,
  created_at timestamp with time zone not null, updated_at timestamp with time zone not null,
  version bigint not null default 0,
  constraint users_email_unique unique (email),
  constraint users_phone_unique unique (phone)
);
create table refresh_tokens (
  id uuid primary key, user_id uuid not null references users(id), token_hash varchar(128) not null unique,
  expires_at timestamp with time zone not null, revoked_at timestamp with time zone,
  created_at timestamp with time zone not null, user_agent varchar(300), correlation_id varchar(100)
);
create index refresh_tokens_user_idx on refresh_tokens(user_id);
create table audit_events (
  id uuid primary key, actor_id uuid, action varchar(80) not null, outcome varchar(20) not null,
  correlation_id varchar(100), created_at timestamp with time zone not null, details varchar(1000)
);
