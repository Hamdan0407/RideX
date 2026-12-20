create table onboarding_command_idempotency (
    subject_id uuid not null,
    idempotency_key varchar(100) not null,
    request_hash varchar(64) not null,
    response_json varchar(8000),
    created_at timestamp with time zone not null,
    primary key (subject_id,idempotency_key)
);
