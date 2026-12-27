package com.ridex.gateway.engagement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.ride.RideEventSigner;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class NotificationService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final RideEventSigner rideSigner;
    private final Release6Events release6Events;
    private final DeviceTokens tokens;
    private final NotificationSender sender;
    private final TransactionTemplate tx;
    private final MeterRegistry metrics;
    public NotificationService(JdbcTemplate db,ObjectMapper json,RideEventSigner rideSigner,Release6Events release6Events,
        DeviceTokens tokens,NotificationSender sender,TransactionTemplate tx,MeterRegistry metrics){
        this.db=db;this.json=json;this.rideSigner=rideSigner;this.release6Events=release6Events;
        this.tokens=tokens;this.sender=sender;this.tx=tx;this.metrics=metrics;
    }
    public record NotificationView(UUID id,String type,String channel,String status,OffsetDateTime createdAt){}
    public List<NotificationView> list(UUID user,int page,int size){
        if(page<0||size<1||size>100||page>Integer.MAX_VALUE/size)throw new IllegalArgumentException("invalid pagination");
        return db.query("select id,type,channel,status,created_at from notifications where recipient_id=? order by created_at desc limit ? offset ?",
            (r,n)->new NotificationView((UUID)r.getObject(1),r.getString(2),r.getString(3),r.getString(4),r.getObject(5,OffsetDateTime.class)),user,size,page*size);
    }
    @Transactional
    public void fromEvent(ConsumerRecord<String,String> record)throws Exception{
        JsonNode event=json.readTree(record.value());
        boolean ride="ridex.ride.v1".equals(record.topic());
        if(!(ride?rideSigner.valid(event):"ridex.finance.v1".equals(record.topic())&&release6Events.valid(event))
            ||!record.key().equals(event.path("partitionKey").asText())||!record.topic().equals(event.path("topic").asText())
            ||!record.key().equals(event.path("aggregateId").asText())
            ||!(ride?"ride-service":"finance-service").equals(event.path("producer").asText())
            ||!"1".equals(event.path("eventVersion").asText()))throw new IllegalArgumentException("invalid notification source event");
        String type=event.path("eventType").asText();
        if(!(ride?java.util.Set.of("RideRequested","DriverAssigned","RideStarted","RideCompleted","RideCancelled").contains(type)
            :java.util.Set.of("PaymentSucceeded","PaymentFailed","RefundRequested","RefundCompleted","RefundFailed").contains(type)))return;
        UUID eventId=UUID.fromString(event.path("eventId").asText());
        String product=db.execute((java.sql.Connection c)->c.getMetaData().getDatabaseProductName());
        int inserted;
        if("PostgreSQL".equals(product))inserted=db.update("insert into notification_event_inbox(event_id,consumed_at) values(?,?) on conflict (event_id) do nothing",eventId,OffsetDateTime.now(ZoneOffset.UTC));
        else{try{inserted=db.update("insert into notification_event_inbox(event_id,consumed_at) values(?,?)",eventId,OffsetDateTime.now(ZoneOffset.UTC));}catch(DuplicateKeyException duplicate){inserted=0;}}
        if(inserted==0)return;
        UUID rideId;
        if(ride)rideId=UUID.fromString(event.path("aggregateId").asText());
        else if(event.path("data").hasNonNull("rideId"))rideId=UUID.fromString(event.path("data").path("rideId").asText());
        else rideId=db.queryForObject("select ride_id from finance_payments where id=?",UUID.class,UUID.fromString(event.path("data").path("paymentId").asText()));
        var rides=db.queryForList("select passenger_id,driver_id from rides where id=?",rideId);
        if(rides.isEmpty())throw new IllegalArgumentException("notification ride not found");
        List<UUID> recipients=new ArrayList<>();recipients.add((UUID)rides.get(0).get("passenger_id"));
        UUID driver=(UUID)rides.get(0).get("driver_id");
        if(ride&&driver!=null){
            var users=db.queryForList("select user_id from drivers where id=?",UUID.class,driver);
            recipients.addAll(users);
        }
        String correlation=event.path("correlationId").asText();
        if(correlation.isBlank())throw new IllegalArgumentException("notification correlation missing");
        for(UUID user:recipients){
            UUID id=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
            db.update("insert into notifications(id,recipient_id,event_id,type,channel,status,created_at,updated_at) values(?,?,?,?,?,?,?,?)",
                id,user,eventId,type,"FCM","PENDING",now,now);
            release6Events.enqueue("notification",id,"NotificationRequested",correlation,
                Map.of("notificationId",id.toString(),"recipientId",user.toString(),"type",type));
        }
    }
    public boolean deliverNext(){
        UUID worker=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        Map<String,Object> row=tx.execute(status->{
            var rows=db.queryForList("select id,recipient_id,type,attempt_count from notifications where status='PENDING' and (next_attempt_at is null or next_attempt_at<=?) and (claimed_until is null or claimed_until<?) order by created_at limit 1 for update skip locked",now,now);
            if(rows.isEmpty())return null;
            var first=rows.get(0);
            db.update("update notifications set claim_owner=?,claimed_until=? where id=?",worker,now.plusMinutes(2),first.get("id"));
            return first;
        });
        if(row==null)return false;
        try{
            List<String> devices=tokens.active((UUID)row.get("recipient_id"));
            if(devices.isEmpty())throw new IllegalStateException("no registered device");
            for(String token:devices)sender.send(token,(String)row.get("type"),(UUID)row.get("id"));
            int changed=db.update("update notifications set status='SENT',claim_owner=null,claimed_until=null,updated_at=? where id=? and claim_owner=? and claimed_until>?",
                OffsetDateTime.now(ZoneOffset.UTC),row.get("id"),worker,OffsetDateTime.now(ZoneOffset.UTC));
            if(changed==1)metrics.counter("ridex.notification.sent").increment();
        }catch(Exception failure){
            int attempts=((Number)row.get("attempt_count")).intValue()+1;
            db.update("update notifications set status=?,attempt_count=?,next_attempt_at=?,last_error=?,claim_owner=null,claimed_until=null,updated_at=? where id=? and claim_owner=?",
                attempts>=5?"FAILED":"PENDING",attempts,OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(Math.min(300,1L<<attempts)),failure.getClass().getSimpleName(),OffsetDateTime.now(ZoneOffset.UTC),row.get("id"),worker);
            metrics.counter(attempts>=5?"ridex.notification.failed":"ridex.notification.retried").increment();
        }
        return true;
    }
    @org.springframework.stereotype.Component
    @ConditionalOnProperty(name="ridex.release6.notification-consumer-enabled",havingValue="true",matchIfMissing=true)
    public static class SourceConsumer{
        private final NotificationService service;
        public SourceConsumer(NotificationService service){this.service=service;}
        @KafkaListener(topics={"ridex.ride.v1","ridex.finance.v1"},groupId="ridex-notification-v1")
        public void receive(ConsumerRecord<String,String> record)throws Exception{service.fromEvent(record);}
    }
    @org.springframework.stereotype.Component
    @ConditionalOnProperty(name="ridex.release6.notification-job-enabled",havingValue="true",matchIfMissing=true)
    public static class DeliveryJob{
        private final NotificationService service;
        public DeliveryJob(NotificationService service){this.service=service;}
        @Scheduled(fixedDelayString="${ridex.release6.notification-poll-ms:5000}")public void drain(){for(int i=0;i<20&&service.deliverNext();i++){} }
    }
}
