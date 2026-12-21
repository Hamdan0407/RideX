create table trip_tracking_metadata (
 ride_id uuid primary key references rides(id),
 driver_id uuid not null references drivers(id),
 started_at timestamp with time zone not null,
 last_location_at timestamp with time zone,
 last_latitude decimal(9,6), last_longitude decimal(9,6),
 accumulated_distance_meters bigint not null default 0,
 updated_at timestamp with time zone not null,
 version bigint not null default 0,
 constraint trip_distance_ck check(accumulated_distance_meters>=0)
);
create index trip_tracking_driver_idx on trip_tracking_metadata(driver_id,updated_at);
