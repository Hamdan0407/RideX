package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.driver.OnboardingEventConsumer;
import com.ridex.gateway.driver.OnboardingEventSigner;
import com.ridex.gateway.driver.OnboardingInbox;
import com.ridex.gateway.driver.OnboardingOutboxService;
import com.ridex.gateway.ride.RideEventConsumer;
import com.ridex.gateway.ride.RideEventSigner;
import com.ridex.gateway.ride.RideOutboxService;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class Release5EventContractTests {
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired RideOutboxService rides;
    @Autowired RideEventSigner rideSigner;
    @Autowired OnboardingOutboxService drivers;
    @Autowired OnboardingEventSigner driverSigner;
    @Autowired OnboardingInbox inbox;
    @Test void rideEventsHaveSignedVersionedEnvelopeAndDeduplicate()throws Exception{
        UUID ride=UUID.randomUUID(),driver=UUID.randomUUID(),offer=UUID.randomUUID();
        var consumer=new RideEventConsumer(json,db,rideSigner);
        Map<String,Map<String,Object>> payloads=Map.ofEntries(
            Map.entry("RideMatchingStarted",Map.of("rideId",ride.toString())),
            Map.entry("DriverOfferCreated",Map.of("rideId",ride.toString(),"driverId",driver.toString(),"offerId",offer.toString())),
            Map.entry("DriverOfferAccepted",Map.of("rideId",ride.toString(),"offerId",offer.toString())),
            Map.entry("DriverOfferRejected",Map.of("rideId",ride.toString(),"offerId",offer.toString())),
            Map.entry("DriverOfferExpired",Map.of("rideId",ride.toString(),"offerId",offer.toString())),
            Map.entry("DriverAssigned",Map.of("rideId",ride.toString(),"driverId",driver.toString())),
            Map.entry("DriverArrived",Map.of("rideId",ride.toString(),"status","DRIVER_WAITING")),
            Map.entry("RideStarted",Map.of("rideId",ride.toString(),"status","RIDE_STARTED")),
            Map.entry("RideCompleted",Map.of("rideId",ride.toString(),"status","RIDE_COMPLETED")),
            Map.entry("NoDriverFound",Map.of("rideId",ride.toString())));
        for(var item:payloads.entrySet()){
            UUID event=rides.enqueue(ride,item.getKey(),"release5-event-contract",ride.toString(),item.getValue());
            String raw=db.queryForObject("select payload from ride_outbox where event_id=?",String.class,event);
            var node=json.readTree(raw);
            assertThat(node.path("eventVersion").asText()).isEqualTo("1");
            assertThat(node.path("topic").asText()).isEqualTo("ridex.ride.v1");
            assertThat(node.path("aggregateId").asText()).isEqualTo(ride.toString());
            assertThat(node.path("correlationId").asText()).isEqualTo("release5-event-contract");
            assertThat(node.path("data").has("phone")).isFalse();
            var record=new ConsumerRecord<String,String>("ridex.ride.v1",0,0,ride.toString(),raw);
            consumer.receive(record);consumer.receive(record);
            assertThat(db.queryForObject("select count(*) from ride_event_receipts where event_id=?",Integer.class,event)).isEqualTo(1);
        }
    }
    @Test void driverPresenceEventsUsePersistentInbox()throws Exception{
        UUID driver=UUID.randomUUID();
        var consumer=new OnboardingEventConsumer(json,inbox,db,driverSigner);
        for(String type:new String[]{"DriverOnline","DriverOffline","DriverLocationUpdated"}){
            String data="{\"driverId\":\""+driver+"\""+("DriverLocationUpdated".equals(type)?",\"locationAt\":\""+OffsetDateTime.now()+"\"":"")+"}";
            UUID event=drivers.enqueue(driver,"Driver",type,"ridex.driver.v1","release5-presence-contract",data);
            String raw=db.queryForObject("select payload from onboarding_outbox where event_id=?",String.class,event);
            var record=new ConsumerRecord<String,String>("ridex.driver.v1",0,0,driver.toString(),raw);
            consumer.receive(record);consumer.receive(record);
            assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)).isEqualTo(1);
        }
    }
}
