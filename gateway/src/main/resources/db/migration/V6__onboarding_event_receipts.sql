create table onboarding_event_receipts (
  event_id uuid primary key,
  event_type varchar(100) not null,
  correlation_id varchar(255),
  causation_id varchar(255),
  received_at timestamp with time zone not null
);
