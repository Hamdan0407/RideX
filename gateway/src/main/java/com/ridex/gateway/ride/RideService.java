package com.ridex.gateway.ride;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.ride.RideModels.*;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RideService {
    private final JdbcTemplate db;
    private final PricingService pricing;
    private final RideOutboxService outbox;
    private final ObjectMapper json;
    private final RideStateMachine states;
    private final com.ridex.gateway.matching.RealtimePublisher realtime;
    private final long postAcceptanceCancellationFeePaise;
    public RideService(JdbcTemplate db,PricingService pricing,RideOutboxService outbox,ObjectMapper json,RideStateMachine states,com.ridex.gateway.matching.RealtimePublisher realtime,@org.springframework.beans.factory.annotation.Value("${ridex.ride.post-acceptance-cancellation-fee-paise}") long postAcceptanceCancellationFeePaise){this.db=db;this.pricing=pricing;this.outbox=outbox;this.json=json;this.states=states;this.realtime=realtime;if(postAcceptanceCancellationFeePaise<0)throw new IllegalArgumentException("negative cancellation fee");this.postAcceptanceCancellationFeePaise=postAcceptanceCancellationFeePaise;}

    @Transactional
    public RideView create(UUID passenger,RideRequest request,String correlation){
        EstimateRequest input=new EstimateRequest(request.category(),request.pickup(),request.destination());
        EstimateView estimate=pricing.calculate(input);
        pricing.saveEstimate(passenger,input,estimate);
        UUID id=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        try{
            db.update("insert into rides(id,passenger_id,estimate_id,category,pickup_latitude,pickup_longitude,destination_latitude,destination_longitude,estimated_distance_meters,estimated_duration_seconds,estimated_total_paise,currency,pricing_version,estimate_breakdown_json,estimate_expires_at,status,cancellation_fee_paise,created_at,updated_at,version,correlation_id) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id,passenger,estimate.estimateId(),request.category(),request.pickup().latitude(),request.pickup().longitude(),
                request.destination().latitude(),request.destination().longitude(),estimate.estimatedDistanceMeters(),estimate.estimatedDurationSeconds(),
                estimate.fare().totalEstimatedFare(),"INR",estimate.pricingVersion(),json.writeValueAsString(estimate.fare()),estimate.expiresAt(),
                "REQUESTED",0,now,now,0,correlation);
        }catch(Exception error){throw new IllegalStateException("ride could not be created",error);}
        audit(id,passenger,"RIDE_REQUESTED",null,"REQUESTED",null,correlation,now);
        outbox.enqueue(id,"RideRequested",correlation,id.toString(),Map.of("rideId",id.toString(),"status","REQUESTED","category",request.category(),"pricingVersion",estimate.pricingVersion()));
        return get(passenger,id,false);
    }

    @Transactional
    public RideView cancel(UUID passenger,UUID id,CancelRequest input,String correlation){
        RideView current=get(passenger,id,false);
        states.validate(current.status(),"CANCELLED_BY_PASSENGER","PASSENGER");
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        long cancellationFee=Set.of("DRIVER_ASSIGNED","DRIVER_ARRIVING","DRIVER_WAITING").contains(current.status())?postAcceptanceCancellationFeePaise:0;
        int changed=db.update("update rides set status='CANCELLED_BY_PASSENGER',cancellation_actor='PASSENGER',cancellation_reason=?,cancellation_fee_paise=?,cancelled_at=?,updated_at=?,version=version+1 where id=? and passenger_id=? and version=? and status in ('REQUESTED','SEARCHING_DRIVER','DRIVER_ASSIGNED','DRIVER_ARRIVING','DRIVER_WAITING')",
            input.reason(),cancellationFee,now,now,id,passenger,input.expectedVersion());
        if(changed!=1)throw new IllegalStateException("ride version conflict");
        audit(id,passenger,"RIDE_CANCELLED",current.status(),"CANCELLED_BY_PASSENGER",input.reason(),correlation,now);
        db.update("update driver_offers set status='CANCELLED',decided_at=?,version=version+1 where ride_id=? and status='PENDING'",now,id);
        var assigned=db.queryForList("select driver_id from ride_assignments where ride_id=? and active=true",UUID.class,id);
        if(!assigned.isEmpty()){
            db.update("update ride_assignments set active=false,released_at=?,version=version+1 where ride_id=?",now,id);
            db.update("update driver_availability set state='ONLINE',updated_at=?,version=version+1 where driver_id=? and state='BUSY'",now,assigned.get(0));
        }
        outbox.enqueue(id,"RideCancelled",correlation,id.toString(),Map.of("rideId",id.toString(),"status","CANCELLED_BY_PASSENGER","cancellationActor","PASSENGER","cancellationFeePaise",cancellationFee));
        realtime.ride(id,"CANCELLED_BY_PASSENGER");
        return get(passenger,id,false);
    }

    /** Reserved internal command; Release 4 does not start matching. */
    @Transactional
    public RideView transitionSystem(UUID id,String target,String reason,long expectedVersion,String correlation){
        RideView current=get(null,id,true);
        states.validate(current.status(),target,"SYSTEM");
        if(reason==null||reason.isBlank()||reason.length()>500||correlation==null||correlation.isBlank())
            throw new IllegalArgumentException("system transition requires reason and correlation");
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        boolean cancelled="CANCELLED_BY_SYSTEM".equals(target);
        int changed=db.update("update rides set status=?,cancellation_actor=?,cancellation_reason=?,cancelled_at=?,updated_at=?,version=version+1 where id=? and version=? and status=?",
            target,cancelled?"SYSTEM":null,cancelled?reason:null,cancelled?now:null,now,id,expectedVersion,current.status());
        if(changed!=1)throw new IllegalStateException("ride version conflict");
        audit(id,null,"RIDE_"+target,current.status(),target,reason,correlation,now);
        if(cancelled)outbox.enqueue(id,"RideCancelled",correlation,id.toString(),Map.of("rideId",id.toString(),"status",target,"cancellationActor","SYSTEM","cancellationFeePaise",0));
        return get(null,id,true);
    }

    public RideView get(UUID actor,UUID id,boolean admin){
        String sql="select * from rides where id=?"+(admin?"":" and passenger_id=?");
        List<RideView> rows=db.query(sql,(rs,n)->map(rs),admin?new Object[]{id}:new Object[]{id,actor});
        if(rows.isEmpty())throw new NoSuchElementException("ride not found");
        return rows.get(0);
    }
    public record AssignedDriver(UUID driverId,String vehicleCategory){}
    public record Tracking(UUID rideId,String status,UUID driverId,Double latitude,Double longitude,OffsetDateTime locationAt){}
    public AssignedDriver assignedDriver(UUID passenger,UUID rideId){
        RideView ride=get(passenger,rideId,false);
        if(Set.of("REQUESTED","SEARCHING_DRIVER","CANCELLED_BY_SYSTEM","FAILED").contains(ride.status()))throw new NoSuchElementException("driver not assigned");
        var rows=db.query("select driver_id,category from rides where id=? and passenger_id=? and driver_id is not null",(r,n)->new AssignedDriver((UUID)r.getObject(1),r.getString(2)),rideId,passenger);
        if(rows.isEmpty())throw new NoSuchElementException("driver not assigned");
        return rows.get(0);
    }
    public Tracking tracking(UUID passenger,UUID rideId){
        RideView ride=get(passenger,rideId,false);
        if(!Set.of("DRIVER_ASSIGNED","DRIVER_ARRIVING","DRIVER_WAITING","RIDE_STARTED").contains(ride.status()))throw new NoSuchElementException("active tracking not available");
        var rows=db.query("select r.driver_id,a.latitude,a.longitude,a.location_at from rides r join driver_availability a on a.driver_id=r.driver_id where r.id=? and r.passenger_id=?",(r,n)->new Tracking(rideId,ride.status(),(UUID)r.getObject(1),r.getObject(2)==null?null:((Number)r.getObject(2)).doubleValue(),r.getObject(3)==null?null:((Number)r.getObject(3)).doubleValue(),r.getObject(4,OffsetDateTime.class)),rideId,passenger);
        if(rows.isEmpty())throw new NoSuchElementException("tracking not available");
        return rows.get(0);
    }

    public Page<RideView> history(UUID passenger,String status,int page,int size,String sort){
        if(page<0||size<1||size>100)throw new IllegalArgumentException("invalid page or size");
        if(status!=null&&!Set.of("REQUESTED","SEARCHING_DRIVER","CANCELLED_BY_PASSENGER","CANCELLED_BY_SYSTEM","FAILED").contains(status))throw new IllegalArgumentException("invalid ride status");
        if(!Set.of("createdAt,desc","createdAt,asc").contains(sort))throw new IllegalArgumentException("invalid ride sort");
        String where=" where passenger_id=?"+(status==null?"":" and status=?");
        Object[] args=status==null?new Object[]{passenger}:new Object[]{passenger,status};
        long total=db.queryForObject("select count(*) from rides"+where,Long.class,args);
        Object[] pageArgs=status==null?new Object[]{passenger,size,(long)page*size}:new Object[]{passenger,status,size,(long)page*size};
        String direction=sort.endsWith("asc")?"asc":"desc";
        List<RideView> rows=db.query("select * from rides"+where+" order by created_at "+direction+",id "+direction+" limit ? offset ?",(rs,n)->map(rs),pageArgs);
        return new Page<>(rows,new Pagination(page,size,total,(total+size-1)/size));
    }

    public Page<AuditView> timeline(UUID actor,UUID rideId,boolean admin,int page,int size){
        get(actor,rideId,admin);
        if(page<0||size<1||size>100)throw new IllegalArgumentException("invalid page or size");
        long total=db.queryForObject("select count(*) from ride_audit_events where ride_id=?",Long.class,rideId);
        List<AuditView> rows=db.query("select * from ride_audit_events where ride_id=? order by created_at asc,id asc limit ? offset ?",
            (r,n)->new AuditView((UUID)r.getObject("id"),(UUID)r.getObject("ride_id"),(UUID)r.getObject("actor_id"),
                r.getString("action"),r.getString("from_status"),r.getString("to_status"),r.getString("reason"),
                r.getString("correlation_id"),r.getObject("created_at",OffsetDateTime.class)),rideId,size,(long)page*size);
        return new Page<>(rows,new Pagination(page,size,total,(total+size-1)/size));
    }

    private void audit(UUID id,UUID actor,String action,String before,String after,String reason,String correlation,OffsetDateTime now){
        db.update("insert into ride_audit_events(id,ride_id,actor_id,action,from_status,to_status,reason,correlation_id,created_at) values(?,?,?,?,?,?,?,?,?)",
            UUID.randomUUID(),id,actor,action,before,after,reason,correlation,now);
    }
    private RideView map(ResultSet r)throws java.sql.SQLException{
        try{
            FareBreakdown fare=json.readValue(r.getString("estimate_breakdown_json"),FareBreakdown.class);
            EstimateView estimate=new EstimateView((UUID)r.getObject("estimate_id"),"INR",r.getString("category"),r.getLong("estimated_distance_meters"),
                r.getLong("estimated_duration_seconds"),fare,r.getString("pricing_version"),r.getObject("estimate_expires_at",OffsetDateTime.class),true);
            return new RideView((UUID)r.getObject("id"),(UUID)r.getObject("passenger_id"),r.getString("category"),
                new Location(r.getDouble("pickup_latitude"),r.getDouble("pickup_longitude")),new Location(r.getDouble("destination_latitude"),r.getDouble("destination_longitude")),
                r.getString("status"),estimate,r.getLong("cancellation_fee_paise"),r.getString("cancellation_actor"),r.getString("cancellation_reason"),
                r.getObject("cancelled_at",OffsetDateTime.class),r.getObject("created_at",OffsetDateTime.class),r.getObject("updated_at",OffsetDateTime.class),
                r.getLong("version"),r.getString("correlation_id"));
        }catch(com.fasterxml.jackson.core.JsonProcessingException error){throw new IllegalStateException("stored fare breakdown invalid",error);}
    }
}
