package com.ridex.gateway.engagement;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name="ridex.release6.order-job-enabled",havingValue="true",matchIfMissing=true)
public class RazorpayOrderJob {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final RazorpayOrders provider;
    private final MeterRegistry metrics;
    private final Release6Events events;
    public RazorpayOrderJob(JdbcTemplate db,TransactionTemplate tx,RazorpayOrders provider,MeterRegistry metrics,Release6Events events){this.db=db;this.tx=tx;this.provider=provider;this.metrics=metrics;this.events=events;}
    @Scheduled(fixedDelayString="${ridex.release6.order-poll-ms:5000}")
    public void drain(){for(int i=0;i<20&&createNext();i++){} }
    public boolean createNext(){
        UUID worker=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        Map<String,Object> row=tx.execute(status->{
            var rows=db.queryForList("select id,current_attempt_id,amount_paise,order_attempts from finance_payments where method='RAZORPAY' and status='PENDING' and provider_order_id is null and order_attempts<5 and (order_next_attempt_at is null or order_next_attempt_at<=?) and (order_claimed_until is null or order_claimed_until<?) order by created_at limit 1 for update skip locked",now,now);
            if(rows.isEmpty())return null;
            var first=rows.get(0);
            db.update("update finance_payments set order_claim_owner=?,order_claimed_until=? where id=?",worker,now.plusMinutes(2),first.get("id"));
            return first;
        });
        if(row==null)return false;
        try{
            String order=provider.create((UUID)row.get("current_attempt_id"),((Number)row.get("amount_paise")).longValue());
            int changed=tx.execute(status->{
                int updated=db.update("update finance_payments set provider_order_id=?,order_claim_owner=null,order_claimed_until=null,updated_at=? where id=? and order_claim_owner=? and order_claimed_until>?",
                    order,OffsetDateTime.now(ZoneOffset.UTC),row.get("id"),worker,OffsetDateTime.now(ZoneOffset.UTC));
                if(updated==1)db.update("update finance_payment_attempts set provider_order_id=?,updated_at=? where id=?",order,OffsetDateTime.now(ZoneOffset.UTC),row.get("current_attempt_id"));
                return updated;
            });
            if(changed==1)metrics.counter("ridex.finance.orders.created").increment();
        }catch(Exception failure){
            int attempts=((Number)row.get("order_attempts")).intValue()+1;
            tx.execute(status->{
                int changed=db.update("update finance_payments set status=?,order_attempts=?,order_next_attempt_at=?,order_last_error=?,order_claim_owner=null,order_claimed_until=null,updated_at=? where id=? and order_claim_owner=?",
                    attempts>=5?"FAILED":"PENDING",attempts,OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(Math.min(300,1L<<attempts)),failure.getClass().getSimpleName(),OffsetDateTime.now(ZoneOffset.UTC),row.get("id"),worker);
                if(changed==1&&attempts>=5){
                    db.update("update finance_payment_attempts set status='FAILED',updated_at=? where id=?",OffsetDateTime.now(ZoneOffset.UTC),row.get("current_attempt_id"));
                    var payment=db.queryForMap("select ride_id from finance_payments where id=?",row.get("id"));
                    db.update("insert into finance_audit(id,payment_id,action,previous_status,next_status,correlation_id,created_at) values(?,?,?,?,?,?,?)",
                        UUID.randomUUID(),row.get("id"),"ORDER_CREATION_FAILED","PENDING","FAILED",row.get("id").toString(),OffsetDateTime.now(ZoneOffset.UTC));
                    events.enqueue("finance",(UUID)row.get("id"),"PaymentFailed",row.get("id").toString(),Map.of("paymentId",row.get("id").toString(),"rideId",payment.get("ride_id").toString(),"status","FAILED"));
                }
                return null;
            });
            metrics.counter(attempts>=5?"ridex.finance.orders.failed":"ridex.finance.orders.retried").increment();
        }
        return true;
    }
}
