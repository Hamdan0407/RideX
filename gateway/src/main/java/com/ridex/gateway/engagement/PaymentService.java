package com.ridex.gateway.engagement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Release6Events events;
    private final byte[] webhookSecret;
    public PaymentService(JdbcTemplate db,ObjectMapper json,Release6Events events,
                          @Value("${ridex.release6.razorpay-webhook-secret:}") String webhookSecret){
        this.db=db;this.json=json;this.events=events;this.webhookSecret=webhookSecret.getBytes(StandardCharsets.UTF_8);
    }
    public record Payment(UUID id,UUID rideId,String method,String status,long amountPaise,String currency,String providerReference,long version){}
    public record Refund(UUID id,UUID paymentId,long amountPaise,String status){}
    public record Payout(UUID id,UUID paymentId,long amountPaise,String status,String reference){}
    public record Reconciliation(long debits,long credits,long imbalance,long imbalancedTransactions,long pendingPayments,long failedOutbox,long lateCaptureAlerts){}
    private Payment map(java.sql.ResultSet r)throws java.sql.SQLException{
        return new Payment((UUID)r.getObject("id"),(UUID)r.getObject("ride_id"),r.getString("method"),r.getString("status"),r.getLong("amount_paise"),r.getString("currency"),r.getString("provider_order_id"),r.getLong("version"));
    }
    @Transactional
    public Payment create(UUID passenger,UUID rideId,String method,String correlation){
        if(!java.util.Set.of("CASH","RAZORPAY").contains(method))throw new IllegalArgumentException("invalid payment method");
        var rides=db.queryForList("select id,passenger_id,driver_id,status,final_total_paise,category from rides where id=? for update",rideId);
        if(rides.isEmpty()||!passenger.equals(rides.get(0).get("passenger_id")))throw new NoSuchElementException("ride not found");
        var ride=rides.get(0);
        if(!"RIDE_COMPLETED".equals(ride.get("status"))||ride.get("final_total_paise")==null)throw new IllegalStateException("completed ride and final fare required");
        var existing=db.query("select * from finance_payments where ride_id=?",(r,n)->map(r),rideId);
        if(!existing.isEmpty()){
            if(!method.equals(existing.get(0).method()))throw new IllegalStateException("ride payment already uses a different method");
            return existing.get(0);
        }
        var commissionRules=db.queryForList("select basis_points from finance_commission_rules where category=?",ride.get("category"));
        if(commissionRules.size()!=1)throw new IllegalStateException("commission rule is not configured");
        int commissionBps=((Number)commissionRules.get(0).get("basis_points")).intValue();
        long amount=((Number)ride.get("final_total_paise")).longValue();
        if(amount<=0)throw new IllegalStateException("positive final fare required");
        UUID id=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into finance_payments(id,ride_id,passenger_id,method,status,amount_paise,currency,commission_basis_points,created_at,updated_at) values(?,?,?,?,?,?,?,?,?,?)",
            id,rideId,passenger,method,"PENDING",amount,"INR",commissionBps,now,now);
        if("RAZORPAY".equals(method)){
            db.update("insert into finance_payment_attempts(id,payment_id,status,created_at,updated_at) values(?,?,?,?,?)",id,id,"PENDING",now,now);
            db.update("update finance_payments set current_attempt_id=? where id=?",id,id);
        }
        audit(id,passenger,"PAYMENT_CREATED",null,"PENDING",correlation);
        events.enqueue("finance",id,"PaymentInitiated",correlation,Map.of("paymentId",id.toString(),"rideId",rideId.toString(),"amountPaise",amount,"status","PENDING"));
        return get(passenger,id);
    }
    @Transactional
    public Payment retry(UUID passenger,UUID paymentId,long expectedVersion,String correlation){
        var rows=db.queryForList("select * from finance_payments where id=? and passenger_id=? for update",paymentId,passenger);
        if(rows.isEmpty())throw new NoSuchElementException("payment not found");
        var row=rows.get(0);
        if(!"RAZORPAY".equals(row.get("method"))||!"FAILED".equals(row.get("status")))throw new IllegalStateException("failed online payment required");
        if(((Number)row.get("version")).longValue()!=expectedVersion)throw new IllegalStateException("payment version conflict");
        UUID attempt=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into finance_payment_attempts(id,payment_id,status,created_at,updated_at) values(?,?,?,?,?)",attempt,paymentId,"PENDING",now,now);
        db.update("update finance_payments set status='PENDING',provider_order_id=null,provider_payment_id=null,current_attempt_id=?,order_attempts=0,order_next_attempt_at=null,order_last_error=null,version=version+1,updated_at=? where id=?",attempt,now,paymentId);
        audit(paymentId,passenger,"PAYMENT_RETRIED","FAILED","PENDING",correlation);
        events.enqueue("finance",paymentId,"PaymentInitiated",correlation,Map.of("paymentId",paymentId.toString(),"rideId",row.get("ride_id").toString(),"amountPaise",row.get("amount_paise"),"status","PENDING"));
        return get(passenger,paymentId);
    }
    public Payment get(UUID passenger,UUID paymentId){
        var result=db.query("select * from finance_payments where id=? and passenger_id=?",(r,n)->map(r),paymentId,passenger);
        if(result.isEmpty())throw new NoSuchElementException("payment not found");
        return result.get(0);
    }
    @Transactional
    public Payment cashCollected(UUID driverUser,UUID paymentId,long expectedVersion,String correlation){
        var rows=db.queryForList("select p.*,r.driver_id,r.category from finance_payments p join rides r on r.id=p.ride_id where p.id=? for update",paymentId);
        if(rows.isEmpty())throw new NoSuchElementException("payment not found");
        var row=rows.get(0);
        Integer owned=db.queryForObject("select count(*) from drivers where id=? and user_id=?",Integer.class,row.get("driver_id"),driverUser);
        if(owned==null||owned!=1)throw new NoSuchElementException("payment not found");
        if(!"CASH".equals(row.get("method")))throw new IllegalStateException("cash payment required");
        if("CAPTURED".equals(row.get("status")))return get((UUID)row.get("passenger_id"),paymentId);
        if(((Number)row.get("version")).longValue()!=expectedVersion)throw new IllegalStateException("payment version conflict");
        if(!"PENDING".equals(row.get("status")))throw new IllegalStateException("payment cannot be collected");
        capture(row,"CASH_COLLECTED",driverUser,correlation);
        return get((UUID)row.get("passenger_id"),paymentId);
    }
    private void capture(Map<String,Object> row,String action,UUID actor,String correlation){
        UUID paymentId=(UUID)row.get("id");long amount=((Number)row.get("amount_paise")).longValue();
        UUID rideId=(UUID)row.get("ride_id");
        var ride=db.queryForMap("select category,driver_id from rides where id=?",rideId);
        Integer bps=row.get("commission_basis_points")==null
            ?db.queryForObject("select basis_points from finance_commission_rules where category=?",Integer.class,ride.get("category"))
            :((Number)row.get("commission_basis_points")).intValue();
        if(bps==null)throw new IllegalStateException("commission rule missing");
        long commission=(Math.addExact(Math.multiplyExact(amount,bps),5000))/10000,driverShare=amount-commission;
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("update finance_payments set status='CAPTURED',version=version+1,updated_at=? where id=?",now,paymentId);
        UUID transaction=UUID.randomUUID();
        ledger(transaction,paymentId,"CAPTURE",row.get("method").equals("CASH")?"DRIVER_CASH":"RAZORPAY_CLEARING","DEBIT",amount,now);
        if(driverShare>0)ledger(transaction,paymentId,"CAPTURE","DRIVER_PAYABLE","CREDIT",driverShare,now);
        if(commission>0)ledger(transaction,paymentId,"CAPTURE","PLATFORM_COMMISSION","CREDIT",commission,now);
        db.update("insert into finance_payouts(id,payment_id,driver_id,amount_paise,status,created_at,updated_at) values(?,?,?,?,?,?,?)",
            UUID.randomUUID(),paymentId,ride.get("driver_id"),driverShare,"PENDING",now,now);
        audit(paymentId,actor,action,"PENDING","CAPTURED",correlation);
        events.enqueue("finance",paymentId,"PaymentSucceeded",correlation,Map.of("paymentId",paymentId.toString(),"rideId",rideId.toString(),"amountPaise",amount,"status","CAPTURED"));
    }
    private void ledger(UUID transaction,UUID payment,String type,String account,String side,long amount,OffsetDateTime now){
        db.update("insert into finance_ledger_entries(id,transaction_id,payment_id,entry_type,account,side,amount_paise,created_at) values(?,?,?,?,?,?,?,?)",
            UUID.randomUUID(),transaction,payment,type,account,side,amount,now);
    }
    @Transactional
    public Refund refund(UUID actor,String role,UUID paymentId,long amount,String reason,String correlation){
        if(!java.util.Set.of("ADMIN","SUPPORT_AGENT").contains(role))throw new AccessDeniedException("refund role denied");
        if(amount<=0||reason==null||reason.isBlank()||reason.length()>500)throw new IllegalArgumentException("invalid refund");
        var rows=db.queryForList("select * from finance_payments where id=? for update",paymentId);
        if(rows.isEmpty())throw new NoSuchElementException("payment not found");
        var payment=rows.get(0);
        if(!"CAPTURED".equals(payment.get("status")))throw new IllegalStateException("captured payment required");
        Long used=db.queryForObject("select coalesce(sum(amount_paise),0) from finance_refunds where payment_id=? and status in ('PENDING','COMPLETED')",Long.class,paymentId);
        if(amount>((Number)payment.get("amount_paise")).longValue()-used)throw new IllegalStateException("refund exceeds available amount");
        UUID id=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into finance_refunds(id,payment_id,amount_paise,reason,status,actor_id,created_at,updated_at) values(?,?,?,?,?,?,?,?)",id,paymentId,amount,reason,"PENDING",actor,now,now);
        audit(paymentId,actor,"REFUND_REQUESTED","CAPTURED","CAPTURED",correlation);
        events.enqueue("finance",paymentId,"RefundRequested",correlation,Map.of("refundId",id.toString(),"paymentId",paymentId.toString(),"amountPaise",amount,"status","PENDING"));
        return new Refund(id,paymentId,amount,"PENDING");
    }
    @Transactional
    public Refund settleCashRefund(UUID actor,String role,UUID paymentId,UUID refundId,String settlementReference,String correlation){
        if(!java.util.Set.of("ADMIN","SUPPORT_AGENT").contains(role))throw new AccessDeniedException("refund role denied");
        if(settlementReference==null||!settlementReference.matches("[A-Za-z0-9_-]{8,100}"))throw new IllegalArgumentException("cash settlement reference required");
        var payments=db.queryForList("select * from finance_payments where id=? for update",paymentId);
        if(payments.isEmpty()||!"CASH".equals(payments.get(0).get("method")))throw new NoSuchElementException("cash payment not found");
        db.update("update finance_refunds set settlement_reference=? where id=? and payment_id=? and status='PENDING'",settlementReference,refundId,paymentId);
        return completeRefund(paymentId,refundId,actor,correlation);
    }
    private Refund completeRefund(UUID paymentId,UUID refundId,UUID actor,String correlation){
        var rows=db.queryForList("select * from finance_refunds where id=? and payment_id=? for update",refundId,paymentId);
        if(rows.isEmpty())throw new NoSuchElementException("refund not found");
        var row=rows.get(0);long amount=((Number)row.get("amount_paise")).longValue();
        if("COMPLETED".equals(row.get("status")))return new Refund(refundId,paymentId,amount,"COMPLETED");
        if(!"PENDING".equals(row.get("status")))throw new IllegalStateException("refund cannot be completed");
        var payment=db.queryForMap("select amount_paise,method,status,ride_id from finance_payments where id=?",paymentId);
        long total=((Number)payment.get("amount_paise")).longValue();
        Long prior=db.queryForObject("select coalesce(sum(amount_paise),0) from finance_refunds where payment_id=? and status='COMPLETED'",Long.class,paymentId);
        if(prior+amount>total)throw new IllegalStateException("refund exceeds captured amount");
        long driverShare=db.queryForObject("select coalesce(sum(amount_paise),0) from finance_ledger_entries where payment_id=? and entry_type='CAPTURE' and account='DRIVER_PAYABLE'",Long.class,paymentId);
        long targetDriverRefund=(Math.addExact(Math.multiplyExact(prior+amount,driverShare),total/2))/total;
        long alreadyDriverRefunded=db.queryForObject("select coalesce(sum(amount_paise),0) from finance_ledger_entries where payment_id=? and entry_type='REFUND' and account in ('DRIVER_PAYABLE','DRIVER_RECEIVABLE') and side='DEBIT'",Long.class,paymentId);
        long driverRefund=targetDriverRefund-alreadyDriverRefunded;
        long commissionRefund=amount-driverRefund;OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        UUID transaction=UUID.randomUUID();
        String payoutStatus=db.queryForObject("select status from finance_payouts where payment_id=?",String.class,paymentId);
        if(driverRefund>0)ledger(transaction,paymentId,"REFUND","PAID".equals(payoutStatus)?"DRIVER_RECEIVABLE":"DRIVER_PAYABLE","DEBIT",driverRefund,now);
        if(commissionRefund>0)ledger(transaction,paymentId,"REFUND","PLATFORM_COMMISSION","DEBIT",commissionRefund,now);
        ledger(transaction,paymentId,"REFUND","CASH".equals(payment.get("method"))?"DRIVER_CASH":"RAZORPAY_CLEARING","CREDIT",amount,now);
        if(!"PAID".equals(payoutStatus))db.update("update finance_payouts set amount_paise=amount_paise-?,updated_at=? where payment_id=?",driverRefund,now,paymentId);
        db.update("update finance_refunds set status='COMPLETED',updated_at=? where id=?",now,refundId);
        if(prior+amount==total)db.update("update finance_payments set status='REFUNDED',version=version+1,updated_at=? where id=?",now,paymentId);
        audit(paymentId,actor,"REFUND_COMPLETED",(String)payment.get("status"),prior+amount==total?"REFUNDED":(String)payment.get("status"),correlation);
        events.enqueue("finance",paymentId,"RefundCompleted",correlation,Map.of("refundId",refundId.toString(),"paymentId",paymentId.toString(),"rideId",payment.get("ride_id").toString(),"amountPaise",amount,"status","COMPLETED"));
        return new Refund(refundId,paymentId,amount,"COMPLETED");
    }
    @Transactional
    public Payout settlePayout(UUID actor,String role,UUID paymentId,String reference,String correlation){
        if(!"ADMIN".equals(role))throw new AccessDeniedException("payout settlement role denied");
        if(reference==null||!reference.matches("[A-Za-z0-9_-]{8,100}"))throw new IllegalArgumentException("payout settlement reference required");
        var payments=db.queryForList("select * from finance_payments where id=? for update",paymentId);
        if(payments.isEmpty())throw new NoSuchElementException("payment not found");
        var payment=payments.get(0);
        Integer pendingRefunds=db.queryForObject("select count(*) from finance_refunds where payment_id=? and status='PENDING'",Integer.class,paymentId);
        if(pendingRefunds!=null&&pendingRefunds>0)throw new IllegalStateException("pending refunds must resolve before payout");
        var rows=db.queryForList("select * from finance_payouts where payment_id=? for update",paymentId);
        if(rows.isEmpty())throw new NoSuchElementException("payout not found");
        var row=rows.get(0);UUID payoutId=(UUID)row.get("id");long amount=((Number)row.get("amount_paise")).longValue();
        if("PAID".equals(row.get("status"))){
            if(reference.equals(row.get("provider_reference")))return new Payout(payoutId,paymentId,amount,"PAID",reference);
            throw new IllegalStateException("payout already settled");
        }
        if(!"PENDING".equals(row.get("status")))throw new IllegalStateException("payout not payable");
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        if(amount>0){
            UUID transaction=UUID.randomUUID();
            ledger(transaction,paymentId,"PAYOUT","DRIVER_PAYABLE","DEBIT",amount,now);
            ledger(transaction,paymentId,"PAYOUT","CASH".equals(payment.get("method"))?"DRIVER_CASH":"BANK_CLEARING","CREDIT",amount,now);
        }
        db.update("update finance_payouts set status='PAID',provider_reference=?,settled_by=?,paid_at=?,updated_at=? where id=?",reference,actor,now,now,payoutId);
        audit(paymentId,actor,"PAYOUT_SETTLED",(String)payment.get("status"),(String)payment.get("status"),correlation);
        events.enqueue("finance",paymentId,"PayoutCompleted",correlation,Map.of("payoutId",payoutId.toString(),"paymentId",paymentId.toString(),"rideId",payment.get("ride_id").toString(),"amountPaise",amount,"status","PAID"));
        return new Payout(payoutId,paymentId,amount,"PAID",reference);
    }
    @Transactional
    public Payment razorpayWebhook(String rawBody,String signature,String eventId,String correlation){
        if(webhookSecret.length<32||signature==null||!signature.matches("[0-9a-fA-F]{64}")||eventId==null||eventId.isBlank())throw new AccessDeniedException("invalid provider callback");
        try{
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(webhookSecret,"HmacSHA256"));
            byte[] actual=mac.doFinal(rawBody.getBytes(StandardCharsets.UTF_8));
            if(!MessageDigest.isEqual(actual,java.util.HexFormat.of().parseHex(signature)))throw new AccessDeniedException("invalid provider callback");
            JsonNode body=json.readTree(rawBody);
            String type=body.path("event").asText();
            if(java.util.Set.of("refund.processed","refund.failed").contains(type))return refundWebhook(body,type,eventId,correlation);
            if(!java.util.Set.of("payment.authorized","payment.captured","payment.failed").contains(type))throw new IllegalArgumentException("unsupported provider event");
            JsonNode entity=body.path("payload").path("payment").path("entity");
            String order=entity.path("order_id").asText(),providerPayment=entity.path("id").asText();
            if(order.isBlank()||providerPayment.isBlank())throw new IllegalArgumentException("provider reference missing");
            var attemptRows=db.queryForList("select id,payment_id from finance_payment_attempts where provider_order_id=?",order);
            if(attemptRows.isEmpty())throw new NoSuchElementException("payment attempt not found");
            UUID attemptId=(UUID)attemptRows.get(0).get("id");
            var payments=db.queryForList("select * from finance_payments where id=? for update",attemptRows.get(0).get("payment_id"));
            if(payments.isEmpty())throw new NoSuchElementException("payment not found");
            var row=payments.get(0);UUID id=(UUID)row.get("id");
            if(!"RAZORPAY".equals(row.get("method"))||!"INR".equals(entity.path("currency").asText())
                ||entity.path("amount").asLong(-1)!=((Number)row.get("amount_paise")).longValue())throw new IllegalArgumentException("provider payment mismatch");
            String known=db.queryForObject("select provider_payment_id from finance_payment_attempts where id=?",String.class,attemptId);
            if(known!=null&&!known.equals(providerPayment))throw new IllegalStateException("provider payment mismatch");
            Integer seen=db.queryForObject("select count(*) from finance_webhook_inbox where provider_event_id=?",Integer.class,eventId);
            if(seen!=null&&seen>0)return get((UUID)row.get("passenger_id"),id);
            int inserted=db.update("insert into finance_webhook_inbox(provider_event_id,payment_id,received_at) values(?,?,?)",eventId,id,OffsetDateTime.now(ZoneOffset.UTC));
            if(inserted!=1)throw new IllegalStateException("webhook receipt not stored");
            if(!attemptId.equals(row.get("current_attempt_id"))){
                if("payment.captured".equals(type))db.update("insert into finance_reconciliation_alerts(id,payment_id,provider_event_id,alert_type,created_at) values(?,?,?,?,?)",
                    UUID.randomUUID(),id,eventId,"LATE_CAPTURE_ON_OLD_ATTEMPT",OffsetDateTime.now(ZoneOffset.UTC));
                return get((UUID)row.get("passenger_id"),id);
            }
            String status=(String)row.get("status");
            if("payment.authorized".equals(type)&&"PENDING".equals(status)){
                db.update("update finance_payments set status='AUTHORIZED',provider_payment_id=?,version=version+1,updated_at=? where id=?",providerPayment,OffsetDateTime.now(ZoneOffset.UTC),id);
                db.update("update finance_payment_attempts set status='AUTHORIZED',provider_payment_id=?,updated_at=? where id=?",providerPayment,OffsetDateTime.now(ZoneOffset.UTC),attemptId);
                audit(id,null,"PAYMENT_AUTHORIZED",status,"AUTHORIZED",correlation);
            }else if("payment.captured".equals(type)&&java.util.Set.of("PENDING","AUTHORIZED").contains(status)){
                db.update("update finance_payments set provider_payment_id=? where id=?",providerPayment,id);
                db.update("update finance_payment_attempts set status='CAPTURED',provider_payment_id=?,updated_at=? where id=?",providerPayment,OffsetDateTime.now(ZoneOffset.UTC),attemptId);
                capture(row,"PAYMENT_CAPTURED",null,correlation);
            }else if("payment.failed".equals(type)&&java.util.Set.of("PENDING","AUTHORIZED").contains(status)){
                db.update("update finance_payments set status='FAILED',provider_payment_id=?,version=version+1,updated_at=? where id=?",providerPayment,OffsetDateTime.now(ZoneOffset.UTC),id);
                db.update("update finance_payment_attempts set status='FAILED',provider_payment_id=?,updated_at=? where id=?",providerPayment,OffsetDateTime.now(ZoneOffset.UTC),attemptId);
                audit(id,null,"PAYMENT_FAILED",status,"FAILED",correlation);
                events.enqueue("finance",id,"PaymentFailed",correlation,Map.of("paymentId",id.toString(),"rideId",row.get("ride_id").toString(),"status","FAILED"));
            }
            return get((UUID)row.get("passenger_id"),id);
        }catch(AccessDeniedException|IllegalArgumentException|IllegalStateException error){throw error;}
        catch(Exception error){throw new IllegalStateException("provider callback processing failed",error);}
    }
    private Payment refundWebhook(JsonNode body,String type,String eventId,String correlation){
        JsonNode entity=body.path("payload").path("refund").path("entity");
        String providerPayment=entity.path("payment_id").asText(),providerRefund=entity.path("id").asText();
        if(providerPayment.isBlank()||providerRefund.isBlank()||!"INR".equals(entity.path("currency").asText()))throw new IllegalArgumentException("invalid refund event");
        var payments=db.queryForList("select * from finance_payments where provider_payment_id=? for update",providerPayment);
        if(payments.isEmpty())throw new NoSuchElementException("payment not found");
        var payment=payments.get(0);UUID paymentId=(UUID)payment.get("id");
        String receipt=entity.path("receipt").asText();
        var refunds=receipt.matches("[0-9a-fA-F-]{36}")
            ?db.queryForList("select * from finance_refunds where id=? and payment_id=? for update",UUID.fromString(receipt),paymentId)
            :db.queryForList("select * from finance_refunds where provider_refund_id=? and payment_id=? for update",providerRefund,paymentId);
        if(refunds.isEmpty())throw new NoSuchElementException("refund not found");
        var refund=refunds.get(0);UUID refundId=(UUID)refund.get("id");
        if(entity.path("amount").asLong(-1)!=((Number)refund.get("amount_paise")).longValue())throw new IllegalArgumentException("refund amount mismatch");
        String known=(String)refund.get("provider_refund_id");
        if(known!=null&&!known.equals(providerRefund))throw new IllegalStateException("refund reference mismatch");
        Integer seen=db.queryForObject("select count(*) from finance_webhook_inbox where provider_event_id=?",Integer.class,eventId);
        if(seen!=null&&seen>0)return get((UUID)payment.get("passenger_id"),paymentId);
        db.update("insert into finance_webhook_inbox(provider_event_id,payment_id,received_at) values(?,?,?)",eventId,paymentId,OffsetDateTime.now(ZoneOffset.UTC));
        db.update("update finance_refunds set provider_refund_id=? where id=?",providerRefund,refundId);
        if("refund.processed".equals(type))completeRefund(paymentId,refundId,null,correlation);
        else if("PENDING".equals(refund.get("status"))){
            db.update("update finance_refunds set status='FAILED',updated_at=? where id=?",OffsetDateTime.now(ZoneOffset.UTC),refundId);
            audit(paymentId,null,"REFUND_FAILED",(String)payment.get("status"),(String)payment.get("status"),correlation);
            events.enqueue("finance",paymentId,"RefundFailed",correlation,Map.of("refundId",refundId.toString(),"paymentId",paymentId.toString(),"rideId",payment.get("ride_id").toString(),"amountPaise",refund.get("amount_paise"),"status","FAILED"));
        }
        return get((UUID)payment.get("passenger_id"),paymentId);
    }
    private void audit(UUID payment,UUID actor,String action,String before,String after,String correlation){
        db.update("insert into finance_audit(id,payment_id,actor_id,action,previous_status,next_status,correlation_id,created_at) values(?,?,?,?,?,?,?,?)",
            UUID.randomUUID(),payment,actor,action,before,after,correlation,OffsetDateTime.now(ZoneOffset.UTC));
    }
    public Reconciliation reconcile(){
        long debits=db.queryForObject("select coalesce(sum(amount_paise),0) from finance_ledger_entries where side='DEBIT'",Long.class);
        long credits=db.queryForObject("select coalesce(sum(amount_paise),0) from finance_ledger_entries where side='CREDIT'",Long.class);
        long pending=db.queryForObject("select count(*) from finance_payments where status in ('PENDING','AUTHORIZED')",Long.class);
        long failed=db.queryForObject("select count(*) from release6_outbox where status='FAILED'",Long.class);
        long imbalanced=db.queryForObject("select count(*) from (select transaction_id from finance_ledger_entries group by transaction_id having sum(case when side='DEBIT' then amount_paise else -amount_paise end)<>0) unbalanced",Long.class);
        long alerts=db.queryForObject("select count(*) from finance_reconciliation_alerts",Long.class);
        return new Reconciliation(debits,credits,debits-credits,imbalanced,pending,failed,alerts);
    }
}
