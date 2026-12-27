package com.ridex.gateway.engagement;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EngagementRateLimiter {
    private final JdbcTemplate db;
    public EngagementRateLimiter(JdbcTemplate db){this.db=db;}
    public static class Exceeded extends RuntimeException{}
    @Transactional
    public void check(UUID user,String action,int maxPerMinute){
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        String product=db.execute((java.sql.Connection c)->c.getMetaData().getDatabaseProductName());
        if("PostgreSQL".equals(product))db.update("insert into engagement_rate_limits(user_id,action,window_start,request_count) values(?,?,?,0) on conflict(user_id,action) do nothing",user,action,now);
        else if(db.queryForObject("select count(*) from engagement_rate_limits where user_id=? and action=?",Integer.class,user,action)==0){
            try{db.update("insert into engagement_rate_limits(user_id,action,window_start,request_count) values(?,?,?,0)",user,action,now);}
            catch(org.springframework.dao.DuplicateKeyException ignored){}
        }
        var row=db.queryForMap("select window_start,request_count from engagement_rate_limits where user_id=? and action=? for update",user,action);
        OffsetDateTime started=com.ridex.gateway.matching.DriverPresenceService.asTime(row.get("window_start"));
        int count=((Number)row.get("request_count")).intValue();
        if(started.isBefore(now.minusMinutes(1))){count=0;started=now;}
        if(count>=maxPerMinute)throw new Exceeded();
        db.update("update engagement_rate_limits set window_start=?,request_count=? where user_id=? and action=?",started,count+1,user,action);
    }
}
