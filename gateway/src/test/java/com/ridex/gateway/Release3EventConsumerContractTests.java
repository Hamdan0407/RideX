package com.ridex.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import static org.assertj.core.api.Assertions.assertThat;

@EmbeddedKafka(partitions=1,topics={"ridex.driver.v1","ridex.driver.v1.dlq.v1"})
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:ridex_event_contract;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}","spring.kafka.consumer.auto-offset-reset=earliest",
    "ridex.onboarding.consumer-enabled=true","ridex.onboarding.consumer-group=release3-event-contract-test",
    "ridex.onboarding.publisher-enabled=false"})
class Release3EventConsumerContractTests {
    @Autowired KafkaTemplate<String,String> kafka;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper mapper;
    @Autowired com.ridex.gateway.driver.OnboardingEventSigner signer;

    @Test void everyRelease3EventIsConsumedOnceWithCompatibleEnvelope() throws Exception {
        for(String type:new String[]{"DriverRegistered","DriverProfileUpdated","DriverDocumentsSubmitted","DriverDocumentApproved",
                "DriverDocumentRejected","DriverDocumentDeleted","VehicleRegistered","VehicleApproved","VehicleRejected","DriverApproved","DriverRejected"}) {
            UUID eventId=UUID.randomUUID(),driver=UUID.randomUUID(),document=UUID.randomUUID(),vehicle=UUID.randomUUID();
            Map<String,Object> data=new LinkedHashMap<>();data.put("driverId",driver.toString());
            if(type.equals("DriverRegistered") || type.equals("DriverProfileUpdated"))data.put("userId",UUID.randomUUID().toString());
            if(type.startsWith("DriverDocument"))data.put("documentId",document.toString());
            if(type.equals("DriverDocumentsSubmitted")){data.put("documentId",document.toString());data.put("documentTypes",new String[]{"DRIVING_LICENSE"});}
            if(type.startsWith("Vehicle")){data.put("vehicleId",vehicle.toString());if(type.equals("VehicleRegistered"))data.put("category","BIKE");}
            UUID aggregate=type.startsWith("Vehicle")?vehicle:driver;
            Map<String,Object> envelope=new LinkedHashMap<>();
            envelope.put("eventId",eventId.toString());envelope.put("eventType",type);envelope.put("eventVersion","1");
            envelope.put("topic","ridex.driver.v1");envelope.put("producer","driver-service");
            envelope.put("consumers",new String[]{"driver-audit-projection"});envelope.put("correlationId","event-contract");
            envelope.put("causationId",UUID.randomUUID().toString());envelope.put("aggregateId",aggregate.toString());
            envelope.put("aggregateType",type.startsWith("Vehicle")?"Vehicle":"Driver");
            envelope.put("occurredAt",OffsetDateTime.now().toString());envelope.put("partitionKey",aggregate.toString());
            envelope.put("data",data);envelope.put("additiveOptionalField","accepted");
            var node=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(envelope);
            node.put("signature",signer.sign(node));
            String payload=mapper.writeValueAsString(node);
            assertThat(payload).doesNotContain("storageKey","password","private/","rawDocument");
            kafka.send("ridex.driver.v1",aggregate.toString(),payload).get();
            kafka.send("ridex.driver.v1",aggregate.toString(),payload).get();
            for(int i=0;i<100 && db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,eventId)==0;i++)Thread.sleep(100);
            assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,eventId)).as(type).isEqualTo(1);
            assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,eventId)).as(type).isEqualTo(1);
            assertThat(db.queryForObject("select correlation_id from onboarding_event_receipts where event_id=?",String.class,eventId)).isEqualTo("event-contract");
            assertThat(db.queryForObject("select causation_id from onboarding_event_receipts where event_id=?",String.class,eventId)).isEqualTo(envelope.get("causationId"));
        }
    }

    @Test void undeclaredOrSensitiveEventsHaveNoBusinessSideEffect() throws Exception {
        for(String mutation:new String[]{"wrong-consumer","sensitive-payload","wrong-producer","unsigned","tampered"}) {
            UUID eventId=UUID.randomUUID(),driver=UUID.randomUUID();
            Map<String,Object> data=new LinkedHashMap<>();data.put("driverId",driver.toString());data.put("userId",UUID.randomUUID().toString());
            if(mutation.equals("sensitive-payload"))data.put("storageKey","private/secret");
            Map<String,Object> envelope=new LinkedHashMap<>();
            envelope.put("eventId",eventId.toString());envelope.put("eventType","DriverRegistered");envelope.put("eventVersion","1");
            envelope.put("topic","ridex.driver.v1");envelope.put("producer",mutation.equals("wrong-producer")?"untrusted-service":"driver-service");
            envelope.put("consumers",new String[]{mutation.equals("wrong-consumer")?"other-service":"driver-audit-projection"});
            envelope.put("correlationId","invalid-event");envelope.put("causationId","");envelope.put("aggregateId",driver.toString());
            envelope.put("aggregateType","Driver");envelope.put("occurredAt",OffsetDateTime.now().toString());
            envelope.put("partitionKey",driver.toString());envelope.put("data",data);
            var node=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(envelope);
            if(!mutation.equals("unsigned"))node.put("signature",signer.sign(node));
            if(mutation.equals("tampered"))((com.fasterxml.jackson.databind.node.ObjectNode)node.get("data")).put("userId",UUID.randomUUID().toString());
            kafka.send("ridex.driver.v1",driver.toString(),mapper.writeValueAsString(node)).get();
            for(int i=0;i<100&&db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,eventId)==0;i++)Thread.sleep(20);
            assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,eventId)).isZero();
            assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,eventId)).isZero();
        }
    }
    @Test void eventSignerRequiresRuntimeSecretAndRejectsTampering() throws Exception {
        org.assertj.core.api.Assertions.assertThatThrownBy(()->new com.ridex.gateway.driver.OnboardingEventSigner("short",mapper))
            .isInstanceOf(IllegalArgumentException.class);
        var event=mapper.createObjectNode().put("eventId",UUID.randomUUID().toString());
        event.put("signature",signer.sign(event));
        assertThat(signer.valid(event)).isTrue();
        event.put("eventId",UUID.randomUUID().toString());
        assertThat(signer.valid(event)).isFalse();
    }
}
