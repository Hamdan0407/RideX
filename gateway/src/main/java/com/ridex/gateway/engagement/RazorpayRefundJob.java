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
@ConditionalOnProperty(name="ridex.release6.refund-job-enabled",havingValue="true",matchIfMissing=true)
public class RazorpayRefundJob {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final RazorpayRefunds provider;
    private final MeterRegistry metrics;
    private final Release6Events events;
    public RazorpayRefundJob(JdbcTemplate db,TransactionTemplate tx,RazorpayRefunds provider,MeterRegistry metrics,Release6Events events){this.db=db;this.tx=tx;this.provider=provider;this.metrics=metrics;this.events=events;}
    @Scheduled(fixedDelayString="${ridex.release6.refund-poll-ms:5000}")public void drain(){for(int i=0;i<20&&requestNext();i++){} }
    public boolean requestNext(){
        UUID worker=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        Map<String,Object> row=tx.execute(status->{
            var rows=db.queryForList("select f.id,f.amount_paise,f.attempt_count,p.provider_payment_id from finance_refunds f join finance_payments p on p.id=f.payment_id where p.method='RAZORPAY' and f.status='PENDING' and f.provider_refund_id is null and f.attempt_count<5 and (f.next_attempt_at is null or f.next_attempt_at<=?) and (f.claimed_until is null or f.claimed_until<?) order by f.created_at limit 1 for update skip locked",now,now);
            if(rows.isEmpty())return null;
            var first=rows.get(0);
            db.update("update finance_refunds set claim_owner=?,claimed_until=? where id=?",worker,now.plusMinutes(2),first.get("id"));
            return first;
        });
        if(row==null)return false;
        try{
            String id=provider.request((UUID)row.get("id"),(String)row.get("provider_payment_id"),((Number)row.get("amount_paise")).longValue());
            int changed=db.update("update finance_refunds set provider_refund_id=?,claim_owner=null,claimed_until=null,updated_at=? where id=? and claim_owner=? and claimed_until>?",
                id,OffsetDateTime.now(ZoneOffset.UTC),row.get("id"),worker,OffsetDateTime.now(ZoneOffset.UTC));
            if(changed==1)metrics.counter("ridex.finance.refunds.requested").increment();
        }catch(Exception failure){
            int attempts=((Number)row.get("attempt_count")).intValue()+1;
            tx.execute(status->{
                int changed=db.update("update finance_refunds set status=?,attempt_count=?,next_attempt_at=?,last_error=?,claim_owner=null,claimed_until=null,updated_at=? where id=? and claim_owner=?",
                    attempts>=5?"FAILED":"PENDING",attempts,OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(Math.min(300,1L<<attempts)),failure.getClass().getSimpleName(),OffsetDateTime.now(ZoneOffset.UTC),row.get("id"),worker);
                if(changed==1&&attempts>=5){
                    var refund=db.queryForMap("select payment_id,amount_paise from finance_refunds where id=?",row.get("id"));
                    UUID payment=(UUID)refund.get("payment_id");
                    var ride=db.queryForMap("select ride_id,status from finance_payments where id=?",payment);
                    db.update("insert into finance_audit(id,payment_id,action,previous_status,next_status,correlation_id,created_at) values(?,?,?,?,?,?,?)",
                        UUID.randomUUID(),payment,"REFUND_SUBMISSION_FAILED",ride.get("status"),ride.get("status"),row.get("id").toString(),OffsetDateTime.now(ZoneOffset.UTC));
                    events.enqueue("finance",payment,"RefundFailed",row.get("id").toString(),Map.of("refundId",row.get("id").toString(),"paymentId",payment.toString(),"rideId",ride.get("ride_id").toString(),"amountPaise",refund.get("amount_paise"),"status","FAILED"));
                }
                return null;
            });
            metrics.counter(attempts>=5?"ridex.finance.refunds.failed":"ridex.finance.refunds.retried").increment();
        }
        return true;
    }
}
