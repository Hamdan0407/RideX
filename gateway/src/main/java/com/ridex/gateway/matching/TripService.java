package com.ridex.gateway.matching;

import com.ridex.gateway.ride.RideOutboxService;
import com.ridex.gateway.ride.RideStateMachine;
import com.ridex.gateway.ride.PricingService;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TripService {
    private final JdbcTemplate db;
    private final RideStateMachine states;
    private final RideOutboxService outbox;
    private final RealtimePublisher realtime;
    private final PricingService pricing;
    public TripService(JdbcTemplate db,RideStateMachine states,RideOutboxService outbox,RealtimePublisher realtime,PricingService pricing){this.db=db;this.states=states;this.outbox=outbox;this.realtime=realtime;this.pricing=pricing;}
    public record TripState(UUID rideId,String status,UUID driverId,long version){}
    private UUID driver(UUID user){var ids=db.queryForList("select id from drivers where user_id=?",UUID.class,user);if(ids.isEmpty())throw new NoSuchElementException("driver not found");return ids.get(0);}
    @Transactional public TripState arrive(UUID user,UUID ride){return transition(user,ride,"DRIVER_WAITING","DriverArrived",null);}
    @Transactional public TripState start(UUID user,UUID ride){return transition(user,ride,"RIDE_STARTED","RideStarted",null);}
    @Transactional public TripState complete(UUID user,UUID ride){return transition(user,ride,"RIDE_COMPLETED","RideCompleted",null);}
    @Transactional public TripState cancel(UUID user,UUID ride){return transition(user,ride,"CANCELLED_BY_DRIVER","RideCancelled",null,"DRIVER_CANCELLED");}
    @Transactional public TripState arrive(UUID user,UUID ride,long expectedVersion){return transition(user,ride,"DRIVER_WAITING","DriverArrived",expectedVersion);}
    @Transactional public TripState start(UUID user,UUID ride,long expectedVersion){return transition(user,ride,"RIDE_STARTED","RideStarted",expectedVersion);}
    @Transactional public TripState complete(UUID user,UUID ride,long expectedVersion){return transition(user,ride,"RIDE_COMPLETED","RideCompleted",expectedVersion);}
    @Transactional public TripState cancel(UUID user,UUID ride,long expectedVersion){return transition(user,ride,"CANCELLED_BY_DRIVER","RideCancelled",expectedVersion,"DRIVER_CANCELLED");}
    @Transactional public TripState cancel(UUID user,UUID ride,long expectedVersion,String reason){
        if(reason==null||reason.isBlank()||reason.length()>500)throw new IllegalArgumentException("cancellation reason required");
        return transition(user,ride,"CANCELLED_BY_DRIVER","RideCancelled",expectedVersion,reason);
    }
    private TripState transition(UUID user,UUID rideId,String target,String event,Long expectedVersion){return transition(user,rideId,target,event,expectedVersion,null);}
    private TripState transition(UUID user,UUID rideId,String target,String event,Long expectedVersion,String reason){
        UUID driver=driver(user);
        Map<String,Object> row=db.queryForMap("select status,driver_id,version,correlation_id,category,pricing_version,estimated_distance_meters,estimated_duration_seconds from rides where id=? for update",rideId);
        if(!driver.equals(row.get("driver_id")))throw new NoSuchElementException("ride not found");
        String current=(String)row.get("status");
        if(target.equals(current))return new TripState(rideId,current,driver,((Number)row.get("version")).longValue());
        if(expectedVersion!=null&&((Number)row.get("version")).longValue()!=expectedVersion)throw new IllegalStateException("ride version conflict");
        if("DRIVER_WAITING".equals(target)&&"DRIVER_ASSIGNED".equals(current)){
            db.update("update rides set status='DRIVER_ARRIVING',version=version+1,updated_at=? where id=?",OffsetDateTime.now(),rideId);
            audit(rideId,user,"DRIVER_ARRIVING",current,"DRIVER_ARRIVING",(String)row.get("correlation_id"));
            current="DRIVER_ARRIVING";
        }
        states.validate(current,target,"DRIVER");
        OffsetDateTime now=OffsetDateTime.now();
        Long actualDistance=null,actualDuration=null;
        if("RIDE_STARTED".equals(target)){
            var position=db.queryForMap("select latitude,longitude,location_at from driver_availability where driver_id=?",driver);
            OffsetDateTime observed=DriverPresenceService.asTime(position.get("location_at"));
            if(observed==null||observed.isBefore(now.minus(DriverPresenceService.FRESHNESS)))throw new IllegalStateException("recent driver location required");
            db.update("insert into trip_tracking_metadata(ride_id,driver_id,started_at,last_location_at,last_latitude,last_longitude,updated_at) values(?,?,?,?,?,?,?)",rideId,driver,now,observed,position.get("latitude"),position.get("longitude"),now);
        }
        if("RIDE_COMPLETED".equals(target)){
            long distance=((Number)row.get("estimated_distance_meters")).longValue();
            long duration=((Number)row.get("estimated_duration_seconds")).longValue();
            var tracks=db.queryForList("select started_at,last_location_at,accumulated_distance_meters from trip_tracking_metadata where ride_id=? for update",rideId);
            if(!tracks.isEmpty()){
                var track=tracks.get(0);
                long measured=((Number)track.get("accumulated_distance_meters")).longValue();
                OffsetDateTime began=DriverPresenceService.asTime(track.get("started_at"));
                OffsetDateTime last=DriverPresenceService.asTime(track.get("last_location_at"));
                long seconds=last==null?0:java.time.Duration.between(began,last).getSeconds();
                if(measured>0&&seconds>0){distance=measured;duration=seconds;actualDistance=measured;actualDuration=seconds;}
            }
            long total=pricing.finalFare((String)row.get("category"),(String)row.get("pricing_version"),distance,duration);
            db.update("update rides set status=?,actual_distance_meters=?,actual_duration_seconds=?,final_total_paise=?,version=version+1,updated_at=? where id=?",target,actualDistance,actualDuration,total,now,rideId);
        }else if("CANCELLED_BY_DRIVER".equals(target)){
            db.update("update rides set status=?,cancellation_actor='DRIVER',cancellation_reason=?,cancelled_at=?,version=version+1,updated_at=? where id=?",target,reason,now,now,rideId);
        }else db.update("update rides set status=?,version=version+1,updated_at=? where id=?",target,now,rideId);
        audit(rideId,user,event,current,target,(String)row.get("correlation_id"),reason);
        Map<String,Object> data="CANCELLED_BY_DRIVER".equals(target)
            ?Map.of("rideId",rideId.toString(),"status",target,"cancellationActor","DRIVER","cancellationFeePaise",0)
            :Map.of("rideId",rideId.toString(),"status",target);
        outbox.enqueue(rideId,event,(String)row.get("correlation_id"),rideId.toString(),data);
        realtime.ride(rideId,target);
        if("RIDE_COMPLETED".equals(target)||"CANCELLED_BY_DRIVER".equals(target)){
            db.update("update ride_assignments set active=false,released_at=?,version=version+1 where ride_id=?",now,rideId);
            db.update("update driver_availability set state='ONLINE',version=version+1,updated_at=? where driver_id=? and state='BUSY'",now,driver);
        }
        Long version=db.queryForObject("select version from rides where id=?",Long.class,rideId);
        return new TripState(rideId,target,driver,version);
    }
    private void audit(UUID ride,UUID actor,String action,String before,String after,String correlation){audit(ride,actor,action,before,after,correlation,null);}
    private void audit(UUID ride,UUID actor,String action,String before,String after,String correlation,String reason){db.update("insert into ride_audit_events(id,ride_id,actor_id,action,from_status,to_status,reason,correlation_id,created_at) values(?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),ride,actor,action,before,after,reason,correlation,OffsetDateTime.now());}
}
