alter table rides drop constraint ride_status_ck;
alter table rides add constraint ride_status_ck check(status in ('REQUESTED','SEARCHING_DRIVER','DRIVER_ASSIGNED','DRIVER_ARRIVING','DRIVER_WAITING','RIDE_STARTED','RIDE_COMPLETED','CANCELLED_BY_PASSENGER','CANCELLED_BY_DRIVER','CANCELLED_BY_SYSTEM','FAILED'));
alter table rides add column driver_id uuid;
alter table rides add column actual_distance_meters bigint;
alter table rides add column actual_duration_seconds bigint;
alter table rides add column final_total_paise bigint;
create index rides_driver_status_idx on rides(driver_id,status);

create table driver_availability (
 driver_id uuid primary key references drivers(id),
 state varchar(16) not null,
 latitude decimal(9,6), longitude decimal(9,6),
 location_at timestamp with time zone,
 last_seen_at timestamp with time zone,
 updated_at timestamp with time zone not null,
 version bigint not null default 0,
 constraint driver_availability_state_ck check(state in ('OFFLINE','ONLINE','BUSY','SUSPENDED','STALE')),
 constraint driver_availability_lat_ck check(latitude between -90 and 90),
 constraint driver_availability_lon_ck check(longitude between -180 and 180)
);
create index driver_availability_lookup_idx on driver_availability(state,location_at);
create table driver_availability_audit (
 id uuid primary key, driver_id uuid not null references drivers(id),
 actor_id uuid, previous_state varchar(16), next_state varchar(16) not null,
 reason varchar(100), correlation_id varchar(100) not null,
 created_at timestamp with time zone not null
);
create index driver_availability_audit_driver_idx on driver_availability_audit(driver_id,created_at);

create table ride_matching_attempts (
 id uuid primary key, ride_id uuid not null references rides(id),
 attempt_number int not null, status varchar(20) not null,
 reason varchar(100), correlation_id varchar(100) not null,
 created_at timestamp with time zone not null, updated_at timestamp with time zone not null,
 version bigint not null default 0,
 unique(ride_id,attempt_number)
);
create index matching_attempts_ride_idx on ride_matching_attempts(ride_id,status);
create table driver_offers (
 id uuid primary key, ride_id uuid not null references rides(id),
 driver_id uuid not null references drivers(id), attempt_id uuid not null references ride_matching_attempts(id),
 status varchar(16) not null, expires_at timestamp with time zone not null,
 created_at timestamp with time zone not null, decided_at timestamp with time zone,
 version bigint not null default 0,
 constraint driver_offer_status_ck check(status in ('PENDING','ACCEPTED','REJECTED','EXPIRED','CANCELLED')),
 unique(attempt_id,driver_id)
);
create index driver_offers_driver_idx on driver_offers(driver_id,status,expires_at);
create index driver_offers_ride_idx on driver_offers(ride_id,status);
create table ride_assignments (
 id uuid primary key, ride_id uuid not null unique references rides(id),
 driver_id uuid not null references drivers(id), offer_id uuid not null unique references driver_offers(id),
 active boolean not null default true, assigned_at timestamp with time zone not null,
 released_at timestamp with time zone, version bigint not null default 0
);
create index ride_assignments_driver_idx on ride_assignments(driver_id,active);
