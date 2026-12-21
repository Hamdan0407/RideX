package com.ridex.gateway.matching;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="ridex.matching.enabled",havingValue="true",matchIfMissing=true)
public class PresenceRecoveryJob {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    public PresenceRecoveryJob(JdbcTemplate db,StringRedisTemplate redis){this.db=db;this.redis=redis;}
    @Scheduled(fixedDelayString="${ridex.matching.presence-refresh-ms:30000}")
    @org.springframework.transaction.annotation.Transactional
    public void reconcile(){
        OffsetDateTime now=OffsetDateTime.now();
        var revoked=db.queryForList("select a.driver_id,a.state,d.status as approval from driver_availability a join drivers d on d.id=a.driver_id where a.state in ('ONLINE','STALE') and d.status<>'APPROVED'");
        for(var row:revoked){
            UUID id=(UUID)row.get("driver_id");
            String next="SUSPENDED".equals(row.get("approval"))?"SUSPENDED":"OFFLINE";
            int changed=db.update("update driver_availability set state=?,updated_at=?,version=version+1 where driver_id=? and state=?",next,now,id,row.get("state"));
            if(changed==1)db.update("insert into driver_availability_audit(id,driver_id,previous_state,next_state,reason,correlation_id,created_at) values(?,?,?,?,?,?,?)",UUID.randomUUID(),id,row.get("state"),next,"APPROVAL_CHANGED","presence-recovery",now);
            redis.opsForGeo().remove("ridex:drivers:geo:v1",id.toString());
        }
        var stale=db.queryForList("select driver_id from driver_availability where state='ONLINE' and (location_at is null or location_at<?)",UUID.class,now.minus(DriverPresenceService.FRESHNESS));
        for(UUID id:stale){
            int changed=db.update("update driver_availability set state='STALE',updated_at=?,version=version+1 where driver_id=? and state='ONLINE' and (location_at is null or location_at<?)",now,id,now.minus(DriverPresenceService.FRESHNESS));
            if(changed==1){
                db.update("insert into driver_availability_audit(id,driver_id,previous_state,next_state,reason,correlation_id,created_at) values(?,?,?,?,?,?,?)",UUID.randomUUID(),id,"ONLINE","STALE","LOCATION_EXPIRED","presence-recovery",now);
                redis.opsForGeo().remove("ridex:drivers:geo:v1",id.toString());
            }
        }
        var unavailable=db.queryForList("select a.driver_id from driver_availability a join drivers d on d.id=a.driver_id where a.state<>'ONLINE' or d.status<>'APPROVED'",UUID.class);
        for(UUID id:unavailable)redis.opsForGeo().remove("ridex:drivers:geo:v1",id.toString());
        var online=db.queryForList("select a.driver_id,a.longitude,a.latitude from driver_availability a join drivers d on d.id=a.driver_id where a.state='ONLINE' and a.location_at>=? and d.status='APPROVED'",now.minus(DriverPresenceService.FRESHNESS));
        for(var row:online)redis.opsForGeo().add("ridex:drivers:geo:v1",new Point(((Number)row.get("longitude")).doubleValue(),((Number)row.get("latitude")).doubleValue()),row.get("driver_id").toString());
    }
}
