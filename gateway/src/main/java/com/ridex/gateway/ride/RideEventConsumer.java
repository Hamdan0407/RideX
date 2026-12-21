package com.ridex.gateway.ride;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name="ridex.ride.consumer-enabled",havingValue="true",matchIfMissing=true)
public class RideEventConsumer {
    private final ObjectMapper json;
    private final JdbcTemplate db;
    private final RideEventSigner signer;
    public RideEventConsumer(ObjectMapper json,JdbcTemplate db,RideEventSigner signer){this.json=json;this.db=db;this.signer=signer;}
    @KafkaListener(topics="${ridex.ride.topic:ridex.ride.v1}",groupId="${ridex.ride.consumer-group:ridex-ride-audit-v1}")
    @Transactional
    public void receive(ConsumerRecord<String,String> record)throws Exception{
        JsonNode event=json.readTree(record.value());
        if(!signer.valid(event)||!"1".equals(event.path("eventVersion").asText())||!record.topic().equals(event.path("topic").asText())
            ||!"ride-service".equals(event.path("producer").asText())||!record.key().equals(event.path("partitionKey").asText())
            ||!record.key().equals(event.path("aggregateId").asText())||!"Ride".equals(event.path("aggregateType").asText()))
            throw new IllegalArgumentException("invalid ride event envelope");
        String type=event.path("eventType").asText();
        if(!Set.of("RideRequested","RideCancelled","RideMatchingStarted","DriverOfferCreated","DriverOfferAccepted","DriverOfferRejected","DriverOfferExpired","DriverAssigned","DriverArrived","RideStarted","RideCompleted","NoDriverFound").contains(type)||event.path("correlationId").asText().isBlank()
            ||event.path("causationId").asText().isBlank()||!event.path("data").isObject()
            ||!event.path("aggregateId").asText().equals(event.path("data").path("rideId").asText())
            ||!event.path("consumers").isArray()||event.path("consumers").size()!=1
            ||!"ride-audit-projection".equals(event.path("consumers").get(0).asText()))
            throw new IllegalArgumentException("invalid ride event contract");
        for(String forbidden:new String[]{"email","phone","password","rawDocument","payment","pickup","destination"})
            if(event.path("data").has(forbidden))throw new IllegalArgumentException("sensitive ride event data");
        JsonNode data=event.path("data");
        if("RideRequested".equals(type)){
            if(!"REQUESTED".equals(data.path("status").asText())
                ||!Set.of("BIKE","MINI","SEDAN").contains(data.path("category").asText())
                ||data.path("pricingVersion").asText().isBlank())throw new IllegalArgumentException("invalid ride request event data");
        }else if("RideCancelled".equals(type)&&(!Set.of("CANCELLED_BY_PASSENGER","CANCELLED_BY_SYSTEM","CANCELLED_BY_DRIVER").contains(data.path("status").asText())
            ||!Set.of("PASSENGER","SYSTEM","DRIVER").contains(data.path("cancellationActor").asText())
            ||(data.path("cancellationFeePaise").isMissingNode())||!data.path("cancellationFeePaise").canConvertToLong()
            ||data.path("cancellationFeePaise").asLong()<0))throw new IllegalArgumentException("invalid ride cancellation event data");
        if(Set.of("DriverOfferCreated","DriverOfferAccepted","DriverOfferRejected","DriverOfferExpired").contains(type))UUID.fromString(data.path("offerId").asText());
        if(Set.of("DriverOfferCreated","DriverAssigned").contains(type))UUID.fromString(data.path("driverId").asText());
        UUID eventId=UUID.fromString(event.path("eventId").asText());
        UUID.fromString(record.key());OffsetDateTime.parse(event.path("occurredAt").asText());
        String product=db.execute((java.sql.Connection c)->c.getMetaData().getDatabaseProductName());
        int inserted;
        if("PostgreSQL".equals(product))inserted=db.update("insert into ride_event_inbox(event_id,consumed_at) values(?,?) on conflict (event_id) do nothing",eventId,OffsetDateTime.now(ZoneOffset.UTC));
        else{try{inserted=db.update("insert into ride_event_inbox(event_id,consumed_at) values(?,?)",eventId,OffsetDateTime.now(ZoneOffset.UTC));}catch(DuplicateKeyException duplicate){inserted=0;}}
        if(inserted==1)db.update("insert into ride_event_receipts(event_id,event_type,correlation_id,received_at) values(?,?,?,?)",eventId,type,event.path("correlationId").asText(),OffsetDateTime.now(ZoneOffset.UTC));
    }
}
