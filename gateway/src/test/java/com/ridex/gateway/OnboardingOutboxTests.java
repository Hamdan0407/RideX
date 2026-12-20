package com.ridex.gateway;

import com.ridex.gateway.driver.OnboardingEventBroker;
import com.ridex.gateway.driver.OnboardingInbox;
import com.ridex.gateway.driver.OnboardingOutboxPublisher;
import com.ridex.gateway.driver.OnboardingOutboxService;
import com.ridex.gateway.driver.DriverStatusService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties="ridex.onboarding.outbox-poll-ms=3600000")
class OnboardingOutboxTests {
    @Autowired OnboardingOutboxService outbox;
    @Autowired OnboardingOutboxPublisher publisher;
    @Autowired OnboardingInbox inbox;
    @Autowired JdbcTemplate db;
    @Autowired DriverStatusService statuses;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired com.ridex.gateway.driver.OnboardingEventSigner signer;
    @MockBean OnboardingEventBroker broker;
    @org.junit.jupiter.api.BeforeEach void clearOutbox(){db.update("delete from onboarding_outbox");}

    @Test void publishesOnlyAfterAcknowledgementAndDeduplicatesConsumption() throws Exception {
        UUID aggregate=UUID.randomUUID();
        UUID event=outbox.enqueue(aggregate,"Driver","DriverRegistered","ridex.driver.v1","corr-1","{}");
        assertThat(db.queryForObject("select published_at from onboarding_outbox where event_id=?",Object.class,event)).isNull();
        assertThat(publisher.publishNext()).isTrue();
        verify(broker).publish(eq(event),eq("ridex.driver.v1"),eq(aggregate.toString()),contains("DriverRegistered"));
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
        final int[] effects={0};
        assertThat(inbox.consumeOnce(event,()->effects[0]++)).isTrue();
        assertThat(inbox.consumeOnce(event,()->effects[0]++)).isFalse();
        assertThat(effects[0]).isEqualTo(1);
    }

    @Test void brokerFailureRetainsEventForRetry() throws Exception {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","corr-2","{}");
        doThrow(new IllegalStateException("broker unavailable")).when(broker).publish(eq(event),anyString(),anyString(),anyString());
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
        assertThat(db.queryForObject("select retry_count from onboarding_outbox where event_id=?",Integer.class,event)).isEqualTo(1);
    }
    @Test void driverCannotBeApprovedWithoutRequiredDocumentsAndVehicle() {
        UUID driver=UUID.randomUUID(); UUID user=UUID.randomUUID();
        var now=java.time.OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Test Driver","APPLICATION_STARTED",now,now);
        assertThat(statuses.recalculate(driver,"status-test")).isEqualTo("UNDER_REVIEW");
        assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=? and event_type='DriverApproved'",Integer.class,driver)).isZero();
    }
    @Test void exhaustedBrokerFailuresEnterFailedState() throws Exception {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","corr-failed","{}");
        doThrow(new IllegalStateException("broker unavailable")).when(broker).publish(eq(event),anyString(),anyString(),anyString());
        for(int i=0;i<5;i++) {
            db.update("update onboarding_outbox set next_attempt_at=? where event_id=?",java.time.OffsetDateTime.now().minusMinutes(1),event);
            assertThat(publisher.publishNext()).isTrue();
        }
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("FAILED");
        assertThat(db.queryForObject("select retry_count from onboarding_outbox where event_id=?",Integer.class,event)).isEqualTo(5);
    }
    @Test void permanentBrokerFailureDeadLettersImmediately() throws Exception {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","corr-permanent","{}");
        doThrow(new com.ridex.gateway.driver.PermanentDeliveryException("invalid topic")).when(broker).publish(eq(event),anyString(),anyString(),anyString());
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("FAILED");
    }
    @Test void failedEventCanBeAuditedAndReplayedWithoutChangingItsEventId() throws Exception {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","replay-test","{}");
        doThrow(new com.ridex.gateway.driver.PermanentDeliveryException("bad broker"))
            .doNothing().when(broker).publish(eq(event),anyString(),anyString(),anyString());
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("FAILED");
        UUID operator=UUID.randomUUID();
        assertThat(publisher.replayFailed(event,operator,"replay-correlation")).isTrue();
        assertThat(publisher.replayFailed(event,operator,"replay-correlation")).isFalse();
        assertThat(db.queryForObject("select count(*) from onboarding_audit_events where action='OUTBOX_REPLAY_REQUESTED' and reason=?",Integer.class,event.toString())).isEqualTo(1);
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
    }
    @Test void vehicleDocumentsCannotSubstituteForDriverDocuments() {
        UUID driver=UUID.randomUUID(),user=UUID.randomUUID(),vehicle=UUID.randomUUID();
        var now=java.time.OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at,admin_approved) values(?,?,?,?,?,?,?)",driver,user,"Status Test","UNDER_REVIEW",now,now,true);
        db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",vehicle,driver,"BIKE",vehicle.toString(),"APPROVED",now,now);
        for(String type:new String[]{"VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE"})
            db.update("insert into driver_documents(id,driver_id,vehicle_id,document_type,storage_key,mime_type,file_size,expiry_date,status,submitted_at) values(?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),driver,vehicle,type,"private/test","application/pdf",10,java.time.LocalDate.now().plusDays(1),"APPROVED",now);
        assertThat(statuses.complete(driver,vehicle,java.util.List.of("VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE"))).isTrue();
        assertThat(statuses.complete(driver,null,java.util.List.of("DRIVING_LICENSE","GOVERNMENT_ID","DRIVER_PHOTO"))).isFalse();
        assertThat(statuses.recalculate(driver,"separation-test")).isEqualTo("UNDER_REVIEW");
    }
    @Test void rollbackRemovesOutboxEvent() {
        UUID aggregate=UUID.randomUUID();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,()->transactions.execute(status->{
            outbox.enqueue(aggregate,"Driver","DriverRegistered","ridex.driver.v1","rollback-test","{}");
            throw new IllegalStateException("abort");
        }));
        assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=?",Integer.class,aggregate)).isZero();
    }
    @Test void eventEnvelopeCarriesRequiredVersionedFieldsWithoutDocumentSecrets() throws Exception {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverDocumentsSubmitted","ridex.driver.v1","corr-contract","{}");
        String payload=db.queryForObject("select payload from onboarding_outbox where event_id=?",String.class,event);
        var envelope=json.readTree(payload);
        for(String field:new String[]{"eventId","eventType","eventVersion","topic","producer","consumers","correlationId","causationId","aggregateId","aggregateType","occurredAt","partitionKey","data","signature"})
            assertThat(envelope.has(field)).as(field).isTrue();
        assertThat(envelope.get("eventVersion").asText()).isEqualTo("1");
        assertThat(signer.valid(envelope)).isTrue();
        assertThat(payload).doesNotContain("storageKey","password","token");
    }
}
