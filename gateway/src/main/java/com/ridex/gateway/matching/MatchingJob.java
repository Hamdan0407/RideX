package com.ridex.gateway.matching;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="ridex.matching.enabled",havingValue="true",matchIfMissing=true)
public class MatchingJob {
    private static final Logger log=LoggerFactory.getLogger(MatchingJob.class);
    private final JdbcTemplate db;
    private final MatchingService matching;
    public MatchingJob(JdbcTemplate db,MatchingService matching){this.db=db;this.matching=matching;}
    @Scheduled(fixedDelayString="${ridex.matching.poll-ms:1000}")
    public void poll(){
        var rides=db.queryForList("select r.id from rides r where r.status in ('REQUESTED','SEARCHING_DRIVER') and not exists(select 1 from driver_offers o where o.ride_id=r.id and o.status='PENDING' and o.expires_at>current_timestamp) order by r.created_at limit 500",UUID.class);
        for(UUID ride:rides)try{matching.advance(ride);}catch(RuntimeException failure){log.warn("matching attempt failed rideId={} type={}",ride,failure.getClass().getSimpleName());}
    }
}
