package com.ridex.gateway.engagement;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RatingService {
    private final JdbcTemplate db;
    private final Release6Events events;
    public RatingService(JdbcTemplate db,Release6Events events){this.db=db;this.events=events;}
    public record Rating(UUID id,UUID rideId,int score,String comment){}
    @Transactional
    public Rating submit(UUID actor,String role,UUID rideId,int score,String comment,String correlation){
        if(!java.util.Set.of("PASSENGER","DRIVER").contains(role))throw new org.springframework.security.access.AccessDeniedException("rating role denied");
        if(score<1||score>5||comment!=null&&comment.length()>1000)throw new IllegalArgumentException("invalid rating");
        var rows=db.queryForList("select id,status,passenger_id,driver_id from rides where id=? for update",rideId);
        if(rows.isEmpty())throw new NoSuchElementException("ride not found");
        var ride=rows.get(0);
        if("PASSENGER".equals(role)&&!actor.equals(ride.get("passenger_id")))throw new NoSuchElementException("ride not found");
        if("DRIVER".equals(role)){
            Integer owned=db.queryForObject("select count(*) from drivers where id=? and user_id=?",Integer.class,ride.get("driver_id"),actor);
            if(owned==null||owned!=1)throw new NoSuchElementException("ride not found");
        }
        if(!"RIDE_COMPLETED".equals(ride.get("status")))throw new IllegalStateException("completed ride required");
        var prior=db.query("select id,score,comment from ride_ratings where ride_id=? and actor_role=?",
            (r,n)->new Rating((UUID)r.getObject(1),rideId,r.getInt(2),r.getString(3)),rideId,role);
        if(!prior.isEmpty()){
            Rating existing=prior.get(0);
            if(existing.score()==score&&java.util.Objects.equals(existing.comment(),comment))return existing;
            throw new IllegalStateException("rating already submitted");
        }
        UUID id=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into ride_ratings(id,ride_id,actor_id,actor_role,score,comment,created_at) values(?,?,?,?,?,?,?)",id,rideId,actor,role,score,comment,now);
        db.update("insert into ride_audit_events(id,ride_id,actor_id,action,correlation_id,created_at) values(?,?,?,?,?,?)",UUID.randomUUID(),rideId,actor,"RATING_SUBMITTED",correlation,now);
        events.enqueue("rating",id,"RatingSubmitted",correlation,Map.of("ratingId",id.toString(),"rideId",rideId.toString(),"score",score));
        return new Rating(id,rideId,score,comment);
    }
}
