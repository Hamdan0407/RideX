alter table finance_payouts add column settled_by uuid;
alter table finance_payouts add column paid_at timestamp with time zone;
create unique index finance_payout_reference_idx on finance_payouts(provider_reference);
