package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.ridex.gateway.ride.RideOutboxPublisher;
import com.ridex.gateway.ride.RideOutboxService;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_KAFKA_BOOTSTRAP",matches=".+")
@SpringBootTest(properties={
    "spring.datasource.url=${RIDEX_TEST_POSTGIS_URL}","spring.datasource.username=${RIDEX_TEST_POSTGIS_USER}",
    "spring.datasource.password=${RIDEX_TEST_POSTGIS_PASSWORD}","spring.datasource.driver-class-name=org.postgresql.Driver",
    "spring.kafka.bootstrap-servers=${RIDEX_TEST_KAFKA_BOOTSTRAP}",
    "spring.kafka.consumer.auto-offset-reset=earliest",
    "ridex.ride.publisher-enabled=false","ridex.ride.consumer-enabled=true",
    "ridex.ride.consumer-group=release5-audit-test-v2","ridex.onboarding.consumer-enabled=false"})
class Release5KafkaDeliveryTests {
    @Autowired JdbcTemplate db;
    @Autowired RideOutboxService outbox;
    @Autowired RideOutboxPublisher publisher;
    @Autowired KafkaTemplate<String,String> kafka;
    @Test void postCommitBrokerAckAndDuplicateDeliveryHaveOneReceipt()throws Exception{
        db.update("delete from ride_outbox");
        UUID ride=UUID.randomUUID();
        UUID event=outbox.enqueue(ride,"RideMatchingStarted","release5-kafka",ride.toString(),Map.of("rideId",ride.toString()));
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
        String payload=db.queryForObject("select payload from ride_outbox where event_id=?",String.class,event);
        kafka.send("ridex.ride.v1",ride.toString(),payload).get(10,TimeUnit.SECONDS);
        for(int i=0;i<100&&db.queryForObject("select count(*) from ride_event_receipts where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
        assertThat(db.queryForObject("select count(*) from ride_event_receipts where event_id=?",Integer.class,event)).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from ride_event_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
    }
}
