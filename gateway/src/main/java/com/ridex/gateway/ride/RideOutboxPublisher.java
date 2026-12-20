package com.ridex.gateway.ride;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RideOutboxPublisher {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final RideEventBroker broker;
    private final MeterRegistry meters;
    public RideOutboxPublisher(JdbcTemplate db,TransactionTemplate transactions,RideEventBroker broker,MeterRegistry meters){
        this.db=db;this.transactions=transactions;this.broker=broker;this.meters=meters;
    }
    public boolean publishNext(){
        UUID worker=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        Map<String,Object> event=transactions.execute(status->{
            var rows=db.queryForList("select id,event_id,topic,partition_key,payload,retry_count from ride_outbox where status='PENDING' and (next_attempt_at is null or next_attempt_at<=?) and (claimed_until is null or claimed_until<?) order by created_at limit 1 for update skip locked",now,now);
            if(rows.isEmpty())return null;
            var row=rows.get(0);
            db.update("update ride_outbox set claim_owner=?,claimed_until=? where id=?",worker,now.plusMinutes(2),row.get("id"));
            return row;
        });
        if(event==null)return false;
        try{
            broker.publish((UUID)event.get("event_id"),(String)event.get("topic"),(String)event.get("partition_key"),(String)event.get("payload"));
            int changed=db.update("update ride_outbox set status='PUBLISHED',published_at=?,claim_owner=null,claimed_until=null where id=? and claim_owner=? and claimed_until>?",OffsetDateTime.now(ZoneOffset.UTC),event.get("id"),worker,OffsetDateTime.now(ZoneOffset.UTC));
            if(changed==1)meters.counter("ridex.ride.outbox.published").increment();
        }catch(Exception failure){
            int attempts=((Number)event.get("retry_count")).intValue()+1;
            String next=attempts>=5||failure instanceof IllegalArgumentException?"FAILED":"PENDING";
            db.update("update ride_outbox set status=?,retry_count=?,next_attempt_at=?,last_error=?,claim_owner=null,claimed_until=null where id=? and claim_owner=?",next,attempts,OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(Math.min(300,1L<<attempts)),failure.getClass().getSimpleName(),event.get("id"),worker);
            meters.counter("ridex.ride.outbox."+(next.equals("FAILED")?"failed":"retried")).increment();
        }
        return true;
    }
}
