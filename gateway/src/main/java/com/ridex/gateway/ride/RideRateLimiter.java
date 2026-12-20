package com.ridex.gateway.ride;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RideRateLimiter {
    private final JdbcTemplate db;
    public RideRateLimiter(JdbcTemplate db){this.db=db;}
    public static final class Exceeded extends RuntimeException {}
    @Transactional
    public void check(UUID subject,String operation,int maximum){
        OffsetDateTime window=OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES);
        String product=db.execute((java.sql.Connection c)->c.getMetaData().getDatabaseProductName());
        int count;
        if("PostgreSQL".equals(product))count=db.queryForObject(
            "insert into ride_api_rate_limits(subject_id,operation,window_start,request_count) values(?,?,?,1) on conflict (subject_id,operation,window_start) do update set request_count=ride_api_rate_limits.request_count+1 returning request_count",
            Integer.class,subject,operation,window);
        else{
            int updated=db.update("update ride_api_rate_limits set request_count=request_count+1 where subject_id=? and operation=? and window_start=?",subject,operation,window);
            if(updated==0)try{db.update("insert into ride_api_rate_limits(subject_id,operation,window_start,request_count) values(?,?,?,1)",subject,operation,window);}
            catch(DuplicateKeyException duplicate){db.update("update ride_api_rate_limits set request_count=request_count+1 where subject_id=? and operation=? and window_start=?",subject,operation,window);}
            count=db.queryForObject("select request_count from ride_api_rate_limits where subject_id=? and operation=? and window_start=?",Integer.class,subject,operation,window);
        }
        if(count>maximum)throw new Exceeded();
    }
}
