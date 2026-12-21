package com.ridex.gateway.engagement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Release6Events {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final byte[] secret;
    private final KafkaTemplate<String,String> kafka;
    private final TransactionTemplate transactions;
    private final MeterRegistry metrics;

    public Release6Events(JdbcTemplate db,ObjectMapper json,@Value("${ridex.release6.event-signing-secret}") String key,
                          KafkaTemplate<String,String> kafka,TransactionTemplate transactions,MeterRegistry metrics){
        if(key.length()<32)throw new IllegalArgumentException("Release 6 event secret must be at least 32 characters");
        this.db=db;this.json=json;this.secret=key.getBytes(StandardCharsets.UTF_8);this.kafka=kafka;
        this.transactions=transactions;this.metrics=metrics;
    }
    private String sign(JsonNode event){
        try{
            ObjectNode copy=event.deepCopy();copy.remove("signature");
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(json.writeValueAsBytes(copy)));
        }catch(Exception error){throw new IllegalStateException("event signing failed",error);}
    }
    public boolean valid(JsonNode event){
        return event!=null&&event.isObject()&&event.path("signature").asText().matches("[0-9a-f]{64}")
            &&MessageDigest.isEqual(event.path("signature").asText().getBytes(StandardCharsets.US_ASCII),sign(event).getBytes(StandardCharsets.US_ASCII));
    }
    /** Caller owns a transaction containing the business change. */
    public UUID enqueue(String domain,UUID aggregateId,String type,String correlation,Map<String,Object> data){
        if(!java.util.Set.of("finance","rating","notification").contains(domain))throw new IllegalArgumentException("invalid event domain");
        if(hasSensitiveField(json.valueToTree(data)))throw new IllegalArgumentException("sensitive event data");
        try{
            UUID eventId=UUID.randomUUID();String topic="ridex."+domain+".v1",producer=domain+"-service";
            String aggregateType=switch(domain){case "finance"->"Payment";case "rating"->"Rating";default->"Notification";};
            ObjectNode envelope=(ObjectNode)json.valueToTree(Map.ofEntries(
                Map.entry("eventId",eventId.toString()),Map.entry("eventType",type),Map.entry("eventVersion","1"),
                Map.entry("topic",topic),Map.entry("producer",producer),Map.entry("consumers",new String[]{domain+"-audit-projection"}),
                Map.entry("correlationId",correlation),Map.entry("causationId",aggregateId.toString()),
                Map.entry("aggregateId",aggregateId.toString()),Map.entry("aggregateType",aggregateType),
                Map.entry("occurredAt",OffsetDateTime.now(ZoneOffset.UTC).toString()),Map.entry("partitionKey",aggregateId.toString()),
                Map.entry("data",data)));
            envelope.put("signature",sign(envelope));
            db.update("insert into release6_outbox(id,event_id,event_type,topic,aggregate_id,partition_key,payload,created_at) values(?,?,?,?,?,?,?,?)",
                UUID.randomUUID(),eventId,type,topic,aggregateId,aggregateId.toString(),json.writeValueAsString(envelope),OffsetDateTime.now(ZoneOffset.UTC));
            return eventId;
        }catch(com.fasterxml.jackson.core.JsonProcessingException error){throw new IllegalStateException("event serialization failed",error);}
    }
    /** Claim commits before network I/O; an expired lease is recovered after restart. */
    public boolean publishNext(){
        UUID worker=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        Map<String,Object> row=transactions.execute(status->{
            var rows=db.queryForList("select id,event_id,topic,partition_key,payload,retry_count from release6_outbox where status='PENDING' and (next_attempt_at is null or next_attempt_at<=?) and (claimed_until is null or claimed_until<?) order by created_at limit 1 for update skip locked",now,now);
            if(rows.isEmpty())return null;
            var first=rows.get(0);
            db.update("update release6_outbox set claim_owner=?,claimed_until=? where id=?",worker,now.plusMinutes(2),first.get("id"));
            return first;
        });
        if(row==null)return false;
        try{
            kafka.send((String)row.get("topic"),(String)row.get("partition_key"),(String)row.get("payload")).get(10,TimeUnit.SECONDS);
            int changed=db.update("update release6_outbox set status='PUBLISHED',published_at=?,claim_owner=null,claimed_until=null where id=? and claim_owner=? and claimed_until>?",
                OffsetDateTime.now(ZoneOffset.UTC),row.get("id"),worker,OffsetDateTime.now(ZoneOffset.UTC));
            if(changed==1)metrics.counter("ridex.release6.outbox.published").increment();
        }catch(Exception failure){
            int attempts=((Number)row.get("retry_count")).intValue()+1;
            boolean terminal=attempts>=5||failure instanceof IllegalArgumentException;
            db.update("update release6_outbox set status=?,retry_count=?,next_attempt_at=?,last_error=?,claim_owner=null,claimed_until=null where id=? and claim_owner=?",
                terminal?"FAILED":"PENDING",attempts,OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(Math.min(300,1L<<attempts)),failure.getClass().getSimpleName(),row.get("id"),worker);
            metrics.counter(terminal?"ridex.release6.outbox.failed":"ridex.release6.outbox.retried").increment();
        }
        return true;
    }
    @Transactional
    public void receive(ConsumerRecord<String,String> record)throws Exception{
        JsonNode event=json.readTree(record.value());
        String domain=record.topic().replace("ridex.","").replace(".v1","");
        if(!java.util.Set.of("finance","rating","notification").contains(domain)||!valid(event)
            ||!"1".equals(event.path("eventVersion").asText())||!record.topic().equals(event.path("topic").asText())
            ||!(domain+"-service").equals(event.path("producer").asText())
            ||!record.key().equals(event.path("aggregateId").asText())||!record.key().equals(event.path("partitionKey").asText())
            ||event.path("correlationId").asText().isBlank()||!event.path("data").isObject()
            ||event.path("causationId").asText().isBlank()
            ||!(switch(domain){case "finance"->"Payment";case "rating"->"Rating";default->"Notification";}).equals(event.path("aggregateType").asText())
            ||!event.path("consumers").isArray()||event.path("consumers").size()!=1
            ||!(domain+"-audit-projection").equals(event.path("consumers").get(0).asText()))throw new IllegalArgumentException("invalid Release 6 event contract");
        String type=event.path("eventType").asText();
        boolean known=switch(domain){
            case "finance"->java.util.Set.of("PaymentInitiated","PaymentSucceeded","PaymentFailed","RefundRequested","RefundCompleted","RefundFailed","PayoutCompleted").contains(type);
            case "rating"->"RatingSubmitted".equals(type);
            default->"NotificationRequested".equals(type);
        };
        String requiredId=switch(domain){case "finance"->"paymentId";case "rating"->"ratingId";default->"notificationId";};
        if(!known||!event.path("aggregateId").asText().equals(event.path("data").path(requiredId).asText()))throw new IllegalArgumentException("invalid Release 6 event payload");
        JsonNode data=event.path("data");
        if(domain.equals("finance")){
            if(type.startsWith("Payment")){
                UUID.fromString(data.path("rideId").asText());
                if(!java.util.Set.of("PENDING","CAPTURED","FAILED").contains(data.path("status").asText()))throw new IllegalArgumentException("invalid payment event status");
                if(!type.equals("PaymentFailed")&&(!data.path("amountPaise").canConvertToLong()||data.path("amountPaise").asLong()<=0))throw new IllegalArgumentException("invalid payment event amount");
            }else{
                UUID.fromString(data.path(type.equals("PayoutCompleted")?"payoutId":"refundId").asText());
                if(!data.path("amountPaise").canConvertToLong()||data.path("amountPaise").asLong()<(type.equals("PayoutCompleted")?0:1))throw new IllegalArgumentException("invalid finance event amount");
                if(!java.util.Set.of("PENDING","COMPLETED","FAILED","PAID").contains(data.path("status").asText()))throw new IllegalArgumentException("invalid finance event status");
            }
        }else if(domain.equals("rating")){
            UUID.fromString(data.path("rideId").asText());
            if(!data.path("score").canConvertToInt()||data.path("score").asInt()<1||data.path("score").asInt()>5)throw new IllegalArgumentException("invalid rating event score");
        }else{
            UUID.fromString(data.path("recipientId").asText());
            if(data.path("type").asText().isBlank())throw new IllegalArgumentException("invalid notification event type");
        }
        if(hasSensitiveField(event.path("data")))throw new IllegalArgumentException("sensitive event data");
        UUID eventId=UUID.fromString(event.path("eventId").asText());
        UUID.fromString(record.key());OffsetDateTime.parse(event.path("occurredAt").asText());
        String product=db.execute((java.sql.Connection c)->c.getMetaData().getDatabaseProductName());
        int inserted;
        if("PostgreSQL".equals(product))inserted=db.update("insert into release6_event_inbox(event_id,consumed_at) values(?,?) on conflict (event_id) do nothing",eventId,OffsetDateTime.now(ZoneOffset.UTC));
        else{try{inserted=db.update("insert into release6_event_inbox(event_id,consumed_at) values(?,?)",eventId,OffsetDateTime.now(ZoneOffset.UTC));}catch(DuplicateKeyException duplicate){inserted=0;}}
        if(inserted==1)db.update("insert into release6_event_receipts(event_id,event_type,received_at) values(?,?,?)",eventId,event.path("eventType").asText(),OffsetDateTime.now(ZoneOffset.UTC));
    }
    private boolean hasSensitiveField(JsonNode node){
        if(node.isObject()){
            var fields=node.fields();
            while(fields.hasNext()){
                var entry=fields.next();
                if(java.util.Set.of("email","phone","password","rawDocument","providerSecret","cardNumber","location","deviceToken").contains(entry.getKey())
                    ||hasSensitiveField(entry.getValue()))return true;
            }
        }else if(node.isArray())for(JsonNode child:node)if(hasSensitiveField(child))return true;
        return false;
    }
    @org.springframework.stereotype.Component
    @ConditionalOnProperty(name="ridex.release6.publisher-enabled",havingValue="true",matchIfMissing=true)
    public static class PublisherJob{
        private final Release6Events events;
        public PublisherJob(Release6Events events){this.events=events;}
        @Scheduled(fixedDelayString="${ridex.release6.outbox-poll-ms:1000}")public void drain(){for(int i=0;i<50&&events.publishNext();i++){} }
    }
    @org.springframework.stereotype.Component
    @ConditionalOnProperty(name="ridex.release6.consumer-enabled",havingValue="true",matchIfMissing=true)
    public static class AuditConsumer{
        private final Release6Events events;
        public AuditConsumer(Release6Events events){this.events=events;}
        @KafkaListener(topics={"ridex.finance.v1","ridex.rating.v1","ridex.notification.v1"},groupId="ridex-release6-audit-v1")
        public void receive(ConsumerRecord<String,String> record)throws Exception{events.receive(record);}
    }
}
