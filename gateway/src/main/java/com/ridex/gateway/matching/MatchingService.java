package com.ridex.gateway.matching;

import com.ridex.gateway.ride.RideOutboxService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MatchingService {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final RideOutboxService outbox;
    private final RealtimePublisher realtime;
    public MatchingService(JdbcTemplate db,StringRedisTemplate redis,RideOutboxService outbox,RealtimePublisher realtime){this.db=db;this.redis=redis;this.outbox=outbox;this.realtime=realtime;}
    public record Offer(UUID id,UUID rideId,UUID driverId,String status,OffsetDateTime expiresAt,long version){}
    public record Assignment(UUID rideId,UUID driverId,String status){}
    private UUID driver(UUID user){List<UUID> rows=db.queryForList("select id from drivers where user_id=?",UUID.class,user);if(rows.isEmpty())throw new NoSuchElementException("driver not found");return rows.get(0);}
    private Offer map(java.sql.ResultSet r)throws java.sql.SQLException{return new Offer((UUID)r.getObject("id"),(UUID)r.getObject("ride_id"),(UUID)r.getObject("driver_id"),r.getString("status"),r.getObject("expires_at",OffsetDateTime.class),r.getLong("version"));}
    public List<Offer> offers(UUID user){return db.query("select * from driver_offers where driver_id=? order by created_at desc limit 100",(r,n)->map(r),driver(user));}
    public Offer offer(UUID user,UUID offerId){List<Offer> rows=db.query("select * from driver_offers where id=? and driver_id=?",(r,n)->map(r),offerId,driver(user));if(rows.isEmpty())throw new NoSuchElementException("offer not found");return rows.get(0);}

    /** Safe to replay after restart. The ride row serializes matching workers. */
    @Transactional
    public void advance(UUID rideId){
        Map<String,Object> ride=db.queryForMap("select id,status,category,pickup_latitude,pickup_longitude,correlation_id from rides where id=? for update",rideId);
        String status=(String)ride.get("status"),correlation=(String)ride.get("correlation_id");
        if("REQUESTED".equals(status)){
            db.update("update rides set status='SEARCHING_DRIVER',version=version+1,updated_at=? where id=?",OffsetDateTime.now(),rideId);
            audit(rideId,null,"MATCHING_STARTED","REQUESTED","SEARCHING_DRIVER",correlation);
            event(rideId,"RideMatchingStarted",correlation,Map.of("rideId",rideId.toString()));
            realtime.ride(rideId,"SEARCHING_DRIVER");
        }else if(!"SEARCHING_DRIVER".equals(status))return;
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        List<Offer> pending=db.query("select * from driver_offers where ride_id=? and status='PENDING' for update",(r,n)->map(r),rideId);
        for(Offer offer:pending){
            if(offer.expiresAt().isAfter(now))return;
            db.update("update driver_offers set status='EXPIRED',decided_at=?,version=version+1 where id=?",now,offer.id());
            event(rideId,"DriverOfferExpired",correlation,Map.of("rideId",rideId.toString(),"offerId",offer.id().toString()));
        }
        Integer attempts=db.queryForObject("select count(*) from ride_matching_attempts where ride_id=?",Integer.class,rideId);
        if(attempts>=20){noDriver(rideId,correlation);return;}
        double lat=((Number)ride.get("pickup_latitude")).doubleValue(),lon=((Number)ride.get("pickup_longitude")).doubleValue();
        var nearby=redis.opsForGeo().radius("ridex:drivers:geo:v1",new Circle(new Point(lon,lat),new Distance(5,Metrics.KILOMETERS)),RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs().includeDistance().sortAscending().limit(100));
        List<UUID> candidates=new ArrayList<>();
        if(nearby!=null)for(var result:nearby.getContent()){
            try{candidates.add(UUID.fromString(result.getContent().getName()));}catch(IllegalArgumentException ignored){}
        }
        for(UUID id:candidates){
            if(db.queryForList("select driver_id from driver_availability where driver_id=? for update",UUID.class,id).isEmpty())continue;
            Integer eligible=db.queryForObject("select count(*) from driver_availability a join drivers d on d.id=a.driver_id join vehicles v on v.driver_id=d.id where a.driver_id=? and a.state='ONLINE' and a.location_at>=? and d.status='APPROVED' and v.status='APPROVED' and v.category=? and not exists(select 1 from driver_offers o where o.ride_id=? and o.driver_id=?) and not exists(select 1 from driver_offers o where o.driver_id=? and o.status='PENDING')",Integer.class,id,now.minus(DriverPresenceService.FRESHNESS),(String)ride.get("category"),rideId,id,id);
            if(eligible==null||eligible==0)continue;
            UUID attempt=UUID.randomUUID(),offer=UUID.randomUUID();
            db.update("insert into ride_matching_attempts(id,ride_id,attempt_number,status,correlation_id,created_at,updated_at) values(?,?,?,?,?,?,?)",attempt,rideId,attempts+1,"OFFERED",correlation,now,now);
            db.update("insert into driver_offers(id,ride_id,driver_id,attempt_id,status,expires_at,created_at) values(?,?,?,?,?,?,?)",offer,rideId,id,attempt,"PENDING",now.plusSeconds(20),now);
            audit(rideId,id,"DRIVER_OFFER_CREATED","SEARCHING_DRIVER","SEARCHING_DRIVER",correlation);
            event(rideId,"DriverOfferCreated",correlation,Map.of("rideId",rideId.toString(),"driverId",id.toString(),"offerId",offer.toString(),"expiresAt",now.plusSeconds(20).toString()));
            realtime.offer(id,rideId,offer);
            return;
        }
        noDriver(rideId,correlation);
    }
    private void noDriver(UUID rideId,String correlation){
        db.update("update rides set status='CANCELLED_BY_SYSTEM',cancellation_actor='SYSTEM',cancellation_reason='NO_DRIVER_FOUND',cancelled_at=?,version=version+1,updated_at=? where id=?",OffsetDateTime.now(),OffsetDateTime.now(),rideId);
        audit(rideId,null,"NO_DRIVER_FOUND","SEARCHING_DRIVER","CANCELLED_BY_SYSTEM",correlation);
        event(rideId,"NoDriverFound",correlation,Map.of("rideId",rideId.toString()));
        event(rideId,"RideCancelled",correlation,Map.of("rideId",rideId.toString(),"status","CANCELLED_BY_SYSTEM","cancellationActor","SYSTEM","cancellationFeePaise",0));
        realtime.ride(rideId,"CANCELLED_BY_SYSTEM");
    }
    @Transactional
    public Assignment accept(UUID user,UUID offerId){return accept(user,offerId,null);}
    @Transactional
    public Assignment accept(UUID user,UUID offerId,Long expectedVersion){
        UUID driver=driver(user);
        Offer initial=offer(user,offerId);
        Map<String,Object> ride=db.queryForMap("select status,driver_id,correlation_id from rides where id=? for update",initial.rideId());
        Offer offer=offer(user,offerId);
        if("ACCEPTED".equals(offer.status())&&driver.equals(ride.get("driver_id")))return new Assignment(offer.rideId(),driver,(String)ride.get("status"));
        if(expectedVersion!=null&&offer.version()!=expectedVersion)throw new IllegalStateException("offer version conflict");
        if(!"PENDING".equals(offer.status())||!"SEARCHING_DRIVER".equals(ride.get("status"))||!offer.expiresAt().isAfter(OffsetDateTime.now()))throw new IllegalStateException("offer unavailable");
        Map<String,Object> availability=db.queryForMap("select a.state,a.location_at,d.status as approval from driver_availability a join drivers d on d.id=a.driver_id where a.driver_id=? for update",driver);
        OffsetDateTime locationAt=DriverPresenceService.asTime(availability.get("location_at"));
        if(!"APPROVED".equals(availability.get("approval"))||!"ONLINE".equals(availability.get("state"))||locationAt==null||locationAt.isBefore(OffsetDateTime.now().minus(DriverPresenceService.FRESHNESS)))throw new IllegalStateException("driver unavailable");
        OffsetDateTime now=OffsetDateTime.now();
        db.update("update driver_availability set state='BUSY',version=version+1,updated_at=? where driver_id=?",now,driver);
        db.update("update rides set status='DRIVER_ASSIGNED',driver_id=?,version=version+1,updated_at=? where id=?",driver,now,offer.rideId());
        db.update("update driver_offers set status='ACCEPTED',decided_at=?,version=version+1 where id=?",now,offerId);
        db.update("insert into ride_assignments(id,ride_id,driver_id,offer_id,assigned_at) values(?,?,?,?,?)",UUID.randomUUID(),offer.rideId(),driver,offerId,now);
        String correlation=(String)ride.get("correlation_id");
        audit(offer.rideId(),user,"DRIVER_ASSIGNED","SEARCHING_DRIVER","DRIVER_ASSIGNED",correlation);
        event(offer.rideId(),"DriverOfferAccepted",correlation,Map.of("rideId",offer.rideId().toString(),"offerId",offerId.toString()));
        event(offer.rideId(),"DriverAssigned",correlation,Map.of("rideId",offer.rideId().toString(),"driverId",driver.toString()));
        realtime.ride(offer.rideId(),"DRIVER_ASSIGNED");
        return new Assignment(offer.rideId(),driver,"DRIVER_ASSIGNED");
    }
    @Transactional
    public Offer reject(UUID user,UUID offerId){return reject(user,offerId,null);}
    @Transactional
    public Offer reject(UUID user,UUID offerId,Long expectedVersion){
        Offer initial=offer(user,offerId);
        db.queryForMap("select id from rides where id=? for update",initial.rideId());
        Offer offer=offer(user,offerId);
        if("REJECTED".equals(offer.status()))return offer;
        if(expectedVersion!=null&&offer.version()!=expectedVersion)throw new IllegalStateException("offer version conflict");
        if(!"PENDING".equals(offer.status()))throw new IllegalStateException("offer unavailable");
        db.update("update driver_offers set status='REJECTED',decided_at=?,version=version+1 where id=? and status='PENDING'",OffsetDateTime.now(),offerId);
        String correlation=db.queryForObject("select correlation_id from rides where id=?",String.class,offer.rideId());
        audit(offer.rideId(),user,"DRIVER_OFFER_REJECTED","SEARCHING_DRIVER","SEARCHING_DRIVER",correlation);
        event(offer.rideId(),"DriverOfferRejected",correlation,Map.of("rideId",offer.rideId().toString(),"offerId",offerId.toString()));
        return offer(user,offerId);
    }
    private void audit(UUID ride,UUID actor,String action,String before,String after,String correlation){db.update("insert into ride_audit_events(id,ride_id,actor_id,action,from_status,to_status,correlation_id,created_at) values(?,?,?,?,?,?,?,?)",UUID.randomUUID(),ride,actor,action,before,after,correlation,OffsetDateTime.now());}
    private void event(UUID ride,String type,String correlation,Map<String,Object> data){outbox.enqueue(ride,type,correlation,ride.toString(),data);}
}
