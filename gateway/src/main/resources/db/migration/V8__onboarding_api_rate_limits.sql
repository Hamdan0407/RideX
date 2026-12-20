create table onboarding_api_rate_limits (
    subject_id uuid not null,
    operation varchar(200) not null,
    window_start timestamp with time zone not null,
    request_count int not null,
    primary key (subject_id,operation,window_start)
);
