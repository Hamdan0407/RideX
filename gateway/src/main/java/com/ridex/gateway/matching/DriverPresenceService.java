package com.ridex.gateway.matching;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import com.ridex.gateway.driver.OnboardingOutboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class DriverPresenceService {
    private static final Logger log=LoggerFactory.getLogger(DriverPresenceService.class);
    public static final Duration FRESHNESS=Duration.ofSeconds(60);
    private static final String GEO="ridex:drivers:geo:v1";
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final OnboardingOutboxService outbox;
    private final RealtimePublisher realtime;
    public DriverPresenceService(JdbcTemplate db,StringRedisTemplate redis,OnboardingOutboxService outbox,RealtimePublisher realtime){this.db=db;this.redis=redis;this.outbox=outbox;this.realtime=realtime;}
    public record Presence(UUID driverId,String state,OffsetDateTime lastSeenAt,OffsetDateTime locationAt,long version){}
    public record Position(double latitude,double longitude,OffsetDateTime observedAt){}
    private UUID driver(UUID user){
        List<UUID> ids=db.queryForList("select id from drivers where user_id=?",UUID.class,user);
        if(ids.isEmpty())throw new NoSuchElementException("driver not found");
        return ids.get(0);
    }
    @Transactional
    public Presence online(UUID user,String correlation){return set(user,"ONLINE",correlation,null);}
    @Transactional
    public Presence online(UUID user,String correlation,long expectedVersion){return set(user,"ONLINE",correlation,expectedVersion);}
    @Transactional
    public Presence offline(UUID user,String correlation){return set(user,"OFFLINE",correlation,null);}
    @Transactional
    public Presence offline(UUID user,String correlation,long expectedVersion){return set(user,"OFFLINE",correlation,expectedVersion);}
    private Presence set(UUID user,String target,String correlation,Long expectedVersion){
        UUID id=driver(user);
        String approval=db.queryForObject("select status from drivers where id=? for update",String.class,id);
        if("ONLINE".equals(target)&&!"APPROVED".equals(approval))throw new IllegalStateException("approved driver required");
        if("SUSPENDED".equals(approval)&&"ONLINE".equals(target))throw new IllegalStateException("driver is suspended");
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into driver_availability(driver_id,state,updated_at) select ?, 'OFFLINE', ? where not exists(select 1 from driver_availability where driver_id=?)",id,now,id);
        Map<String,Object> current=db.queryForMap("select state,version from driver_availability where driver_id=? for update",id);
        String before=(String)current.get("state");
        if("BUSY".equals(before))throw new IllegalStateException("driver is busy");
        if(expectedVersion!=null&&!before.equals(target)&&((Number)current.get("version")).longValue()!=expectedVersion)throw new IllegalStateException("availability version conflict");
        if(!before.equals(target)){
            db.update("update driver_availability set state=?,last_seen_at=?,updated_at=?,version=version+1 where driver_id=?",target,now,now,id);
            db.update("insert into driver_availability_audit(id,driver_id,actor_id,previous_state,next_state,correlation_id,created_at) values(?,?,?,?,?,?,?)",UUID.randomUUID(),id,user,before,target,correlation,now);
            outbox.enqueue(id,"Driver","ONLINE".equals(target)?"DriverOnline":"DriverOffline","ridex.driver.v1",correlation,"{\"driverId\":\""+id+"\"}");
            afterCommit(()->{if("OFFLINE".equals(target))redis.opsForGeo().remove(GEO,id.toString());});
        }
        return get(user);
    }
    @Transactional
    public Presence location(UUID user,Position input,String correlation){return location(user,input,correlation,null);}
    @Transactional
    public Presence location(UUID user,Position input,String correlation,long expectedVersion){return location(user,input,correlation,Long.valueOf(expectedVersion));}
    private Presence location(UUID user,Position input,String correlation,Long expectedVersion){
        if(!Double.isFinite(input.latitude())||!Double.isFinite(input.longitude())||input.latitude() < -90||input.latitude()>90||input.longitude() < -180||input.longitude()>180)
            throw new IllegalArgumentException("invalid coordinates");
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        if(input.observedAt()==null||input.observedAt().isBefore(now.minus(FRESHNESS))||input.observedAt().isAfter(now.plusSeconds(5)))
            throw new IllegalArgumentException("invalid location timestamp");
        UUID id=driver(user);
        List<UUID> activeRides=db.queryForList("select id from rides where driver_id=? and status='RIDE_STARTED' for update",UUID.class,id);
        String approval=db.queryForObject("select status from drivers where id=? for update",String.class,id);
        if(!"APPROVED".equals(approval))throw new IllegalStateException("approved driver required");
        Map<String,Object> row=db.queryForMap("select state,location_at,version from driver_availability where driver_id=? for update",id);
        if(!"ONLINE".equals(row.get("state"))&&!"BUSY".equals(row.get("state")))throw new IllegalStateException("driver is not online");
        if(expectedVersion!=null&&((Number)row.get("version")).longValue()!=expectedVersion)throw new IllegalStateException("availability version conflict");
        OffsetDateTime previous=asTime(row.get("location_at"));
        if(previous!=null&&(input.observedAt().isBefore(previous.plusSeconds(2))))throw new IllegalArgumentException("location update too frequent or replayed");
        var tracking=activeRides.isEmpty()?List.<Map<String,Object>>of():db.queryForList("select ride_id,last_latitude,last_longitude,last_location_at,accumulated_distance_meters from trip_tracking_metadata where ride_id=? for update",activeRides.get(0));
        for(var trip:tracking){
            OffsetDateTime last=asTime(trip.get("last_location_at"));
            if(last!=null&&input.observedAt().isAfter(last)&&trip.get("last_latitude")!=null&&trip.get("last_longitude")!=null){
                long meters=Math.round(distanceMeters(((Number)trip.get("last_latitude")).doubleValue(),((Number)trip.get("last_longitude")).doubleValue(),input.latitude(),input.longitude()));
                long seconds=Math.max(1,Duration.between(last,input.observedAt()).getSeconds());
                if(meters>seconds*80)throw new IllegalArgumentException("implausible location movement");
                db.update("update trip_tracking_metadata set last_latitude=?,last_longitude=?,last_location_at=?,accumulated_distance_meters=accumulated_distance_meters+?,updated_at=?,version=version+1 where ride_id=?",
                    input.latitude(),input.longitude(),input.observedAt(),meters,now,trip.get("ride_id"));
            }
        }
        db.update("update driver_availability set latitude=?,longitude=?,location_at=?,last_seen_at=?,updated_at=?,version=version+1 where driver_id=?",
            input.latitude(),input.longitude(),input.observedAt(),now,now,id);
        Boolean postgres=db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)c->"PostgreSQL".equalsIgnoreCase(c.getMetaData().getDatabaseProductName()));
        if(Boolean.TRUE.equals(postgres))db.update("update driver_availability set position=ST_SetSRID(ST_MakePoint(?,?),4326)::geography where driver_id=?",input.longitude(),input.latitude(),id);
        outbox.enqueue(id,"Driver","DriverLocationUpdated","ridex.driver.v1",correlation,"{\"driverId\":\""+id+"\",\"locationAt\":\""+input.observedAt()+"\"}");
        realtime.location(id,input);
        afterCommit(()->{
            redis.opsForGeo().add(GEO,new Point(input.longitude(),input.latitude()),id.toString());
            redis.opsForValue().set("ridex:drivers:fresh:"+id,input.observedAt().toString(),FRESHNESS);
        });
        return get(user);
    }
    public Presence get(UUID user){
        UUID id=driver(user);
        List<Presence> rows=db.query("select driver_id,state,last_seen_at,location_at,version from driver_availability where driver_id=?",(r,n)->new Presence((UUID)r.getObject(1),r.getString(2),r.getObject(3,OffsetDateTime.class),r.getObject(4,OffsetDateTime.class),r.getLong(5)),id);
        if(rows.isEmpty())return new Presence(id,"OFFLINE",null,null,0);
        return rows.get(0);
    }
    private void afterCommit(Runnable work){TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){try{work.run();}catch(RuntimeException failure){log.warn("Driver location cache refresh failed type={}",failure.getClass().getSimpleName());}}});}
    public static OffsetDateTime asTime(Object value){
        if(value==null)return null;
        if(value instanceof OffsetDateTime time)return time;
        if(value instanceof java.sql.Timestamp time)return time.toInstant().atOffset(ZoneOffset.UTC);
        throw new IllegalStateException("invalid stored timestamp");
    }
    private static double distanceMeters(double lat1,double lon1,double lat2,double lon2){
        double p1=Math.toRadians(lat1),p2=Math.toRadians(lat2),dp=p2-p1,dl=Math.toRadians(lon2-lon1);
        double a=Math.sin(dp/2)*Math.sin(dp/2)+Math.cos(p1)*Math.cos(p2)*Math.sin(dl/2)*Math.sin(dl/2);
        return 6371000*2*Math.atan2(Math.sqrt(a),Math.sqrt(1-a));
    }
}
