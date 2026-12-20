package com.ridex.gateway.driver;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import io.micrometer.core.instrument.MeterRegistry;

@Service
public class OnboardingOutboxPublisher {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final OnboardingEventBroker broker;
    private final MeterRegistry meters;
    public OnboardingOutboxPublisher(JdbcTemplate db, TransactionTemplate transactions, OnboardingEventBroker broker,MeterRegistry meters) {
        this.db = db; this.transactions = transactions; this.broker = broker; this.meters=meters;
    }
    public boolean publishNext() {
        UUID worker = UUID.randomUUID();
        Map<String,Object> row;
        try { row = transactions.execute(status -> {
            var rows = db.queryForList("select id,event_id,topic,partition_key,payload,retry_count from onboarding_outbox where status='PENDING' and (next_attempt_at is null or next_attempt_at<=?) and (claimed_until is null or claimed_until<?) order by created_at limit 1 for update skip locked", OffsetDateTime.now(), OffsetDateTime.now());
            if (rows.isEmpty()) return null;
            var selected = rows.get(0);
            db.update("update onboarding_outbox set claim_owner=?,claimed_until=? where id=?", worker, OffsetDateTime.now().plusMinutes(2), selected.get("id"));
            return selected;
        }); }
        catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException unavailable) {
            meters.counter("ridex.onboarding.outbox.database_unavailable").increment();
            throw unavailable;
        }
        if (row == null) return false;
        UUID id = (UUID) row.get("id");
        try {
            broker.publish((UUID)row.get("event_id"), (String)row.get("topic"), (String)row.get("partition_key"), (String)row.get("payload"));
            db.update("update onboarding_outbox set status='PUBLISHED',published_at=?,claim_owner=null,claimed_until=null where id=? and claim_owner=?",OffsetDateTime.now(),id,worker);
            meters.counter("ridex.onboarding.outbox.published").increment();
        } catch (Exception failure) {
            int attempts = ((Number)row.get("retry_count")).intValue()+1;
            String next = attempts >= 5 || failure instanceof PermanentDeliveryException ? "FAILED" : "PENDING";
            db.update("update onboarding_outbox set status=?,retry_count=?,next_attempt_at=?,last_error=?,claim_owner=null,claimed_until=null where id=? and claim_owner=?",next,attempts,OffsetDateTime.now().plusSeconds(Math.min(300,1L<<attempts)),failure.getClass().getSimpleName(),id,worker);
            meters.counter("ridex.onboarding.outbox."+("FAILED".equals(next)?"failed":"retried")).increment();
        }
        return true;
    }
    public boolean replayFailed(UUID eventId,UUID operator,String correlationId) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            int changed=db.update("update onboarding_outbox set status='PENDING',retry_count=0,next_attempt_at=?,last_error=null,claim_owner=null,claimed_until=null where event_id=? and status='FAILED'",OffsetDateTime.now(),eventId);
            if(changed==0)return false;
            db.update("insert into onboarding_audit_events(id,actor_id,action,outcome,reason,correlation_id,created_at) values(?,?,?,?,?,?,?)",
                UUID.randomUUID(),operator,"OUTBOX_REPLAY_REQUESTED","SUCCESS",eventId.toString(),correlationId,OffsetDateTime.now());
            meters.counter("ridex.onboarding.outbox.replayed").increment();
            return true;
        }));
    }
}
