package com.ridex.gateway.driver;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DriverStatusService {
    private final JdbcTemplate db;
    private final OnboardingOutboxService outbox;
    public DriverStatusService(JdbcTemplate db,OnboardingOutboxService outbox){this.db=db;this.outbox=outbox;}
    @Transactional
    public String recalculate(UUID driverId,String correlationId) {
        String current=db.queryForObject("select status from drivers where id=? for update",String.class,driverId);
        boolean documents=complete(driverId,null,List.of("DRIVING_LICENSE","GOVERNMENT_ID","DRIVER_PHOTO"));
        var vehicleIds=db.queryForList("select id from vehicles where driver_id=? and status='APPROVED'",UUID.class,driverId);
        boolean vehicle=vehicleIds.stream().anyMatch(id->complete(driverId,id,List.of("VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE")));
        Boolean adminApproved=db.queryForObject("select admin_approved from drivers where id=?",Boolean.class,driverId);
        String next=documents&&vehicle&&Boolean.TRUE.equals(adminApproved)?"APPROVED":"UNDER_REVIEW";
        if ("SUSPENDED".equals(current) || "REJECTED".equals(current)) return current;
        if (!next.equals(current)) {
            db.update("update drivers set status=?,updated_at=?,version=version+1 where id=?",next,OffsetDateTime.now(),driverId);
            db.update("insert into onboarding_audit_events(id,driver_id,action,outcome,correlation_id,created_at) values(?,?,?,?,?,?)",UUID.randomUUID(),driverId,"DRIVER_STATUS_"+next,"SUCCESS",correlationId,OffsetDateTime.now());
            if ("APPROVED".equals(next)) outbox.enqueue(driverId,"Driver","DriverApproved","ridex.driver.v1",correlationId,"{\"driverId\":\""+driverId+"\"}");
            else if ("APPROVED".equals(current)) outbox.enqueue(driverId,"Driver","DriverRejected","ridex.driver.v1",correlationId,"{\"driverId\":\""+driverId+"\"}");
        }
        return next;
    }
    public boolean complete(UUID driverId,UUID vehicleId,List<String> required) {
        for (String type: required) {
            boolean expiryRequired=List.of("DRIVING_LICENSE","INSURANCE","POLLUTION_CERTIFICATE").contains(type);
            String validExpiry=expiryRequired ? "expiry_date>=?" : "(expiry_date is null or expiry_date>=?)";
            Integer count=vehicleId==null
                ? db.queryForObject("select count(*) from driver_documents where driver_id=? and vehicle_id is null and document_type=? and status='APPROVED' and "+validExpiry,Integer.class,driverId,type,LocalDate.now())
                : db.queryForObject("select count(*) from driver_documents where driver_id=? and vehicle_id=? and document_type=? and status='APPROVED' and "+validExpiry,Integer.class,driverId,vehicleId,type,LocalDate.now());
            if(count==null||count==0)return false;
        }
        return true;
    }
}
