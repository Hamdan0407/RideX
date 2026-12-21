create table engagement_rate_limits (
 user_id uuid not null,
 action varchar(40) not null,
 window_start timestamp with time zone not null,
 request_count integer not null check (request_count >= 0),
 primary key(user_id,action)
);
