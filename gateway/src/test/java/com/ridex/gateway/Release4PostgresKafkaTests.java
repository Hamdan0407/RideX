package com.ridex.gateway;

import com.ridex.gateway.ride.*;
import com.ridex.gateway.ride.RideModels.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_POSTGRES_URL",matches="jdbc:postgresql:.*")
@EmbeddedKafka(partitions=1,topics={"ridex.ride.v1","ridex.ride.v1.dlq.v1"})
@SpringBootTest(properties={"spring.datasource.url=${RIDEX_TEST_POSTGRES_URL}","spring.datasource.username=postgres",
    "spring.datasource.driver-class-name=org.postgresql.Driver","spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
    "spring.kafka.consumer.auto-offset-reset=earliest",
    "ridex.onboarding.consumer-enabled=false","ridex.ride.publisher-enabled=false","ridex.ride.consumer-enabled=true",
    "ridex.ride.consumer-group=release4-audit-test"})
class Release4PostgresKafkaTests {
    @Autowired JdbcTemplate db;@Autowired RideService rides;@Autowired RideOutboxPublisher publisher;
    @Autowired KafkaTemplate<String,String> kafka;@Autowired TransactionTemplate transactions;
    @Autowired EmbeddedKafkaBroker embedded;
    @Autowired PricingConfiguration configuration;
    UUID passenger;
    RideRequest request(){return new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376));}
    @BeforeEach void setup(){
        db.update("delete from ride_outbox");
        passenger=UUID.randomUUID();
        configuration.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),
            passenger,"PostgreSQL test fixture","release4-pg-test");
    }
    @Test void flywayUpgradeHasOwnedTablesAndNoCrossDomainForeignKey(){
        assertThat(db.queryForObject("select count(*) from flyway_schema_history where success=true",Integer.class)).isGreaterThanOrEqualTo(12);
        for(String table:new String[]{"pricing_rules","fare_estimates","rides","ride_outbox","ride_event_inbox","ride_audit_events"})
            assertThat(db.queryForObject("select count(*) from information_schema.tables where table_name=?",Integer.class,table)).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from information_schema.table_constraints where table_name='rides' and constraint_type='FOREIGN KEY'",Integer.class)).isZero();
    }
    @Test void rollbackPreventsRideAndEventPublication(){
        UUID id=transactions.execute(status->{var ride=rides.create(passenger,request(),"pg-rollback");status.setRollbackOnly();return ride.id();});
        assertThat(db.queryForObject("select count(*) from rides where id=?",Integer.class,id)).isZero();
        assertThat(db.queryForObject("select count(*) from ride_outbox where aggregate_id=?",Integer.class,id)).isZero();
    }
    @Test void committedRidePublishesOnlyAfterKafkaAckAndConsumerDeduplicates()throws Exception{
        var ride=rides.create(passenger,request(),"pg-kafka-ride");
        UUID event=db.queryForObject("select event_id from ride_outbox where aggregate_id=?",UUID.class,ride.id());
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
        String payload=db.queryForObject("select payload from ride_outbox where event_id=?",String.class,event);
        kafka.send("ridex.ride.v1",ride.id().toString(),payload).get(10,TimeUnit.SECONDS);
        for(int i=0;i<60&&db.queryForObject("select count(*) from ride_event_receipts where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
        assertThat(db.queryForObject("select count(*) from ride_event_receipts where event_id=?",Integer.class,event)).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from ride_event_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
    }
    @Test void twoWorkersCannotClaimSamePendingEvent()throws Exception{
        var ride=rides.create(passenger,request(),"pg-claim");
        UUID event=db.queryForObject("select event_id from ride_outbox where aggregate_id=?",UUID.class,ride.id());
        var pool=Executors.newFixedThreadPool(2);
        try{
            var a=pool.submit(()->publisher.publishNext());var b=pool.submit(()->publisher.publishNext());
            a.get(15,TimeUnit.SECONDS);b.get(15,TimeUnit.SECONDS);
        }finally{pool.shutdownNow();}
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
        assertThat(db.queryForObject("select retry_count from ride_outbox where event_id=?",Integer.class,event)).isZero();
    }
    @Test void duplicateCancellationCannotProduceDuplicateAuditOrEvent(){
        var ride=rides.create(passenger,request(),"pg-cancel");
        rides.cancel(passenger,ride.id(),new CancelRequest("Changed plans",0L),"pg-cancel");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,()->rides.cancel(passenger,ride.id(),new CancelRequest("Again",0L),"pg-cancel"));
        assertThat(db.queryForObject("select count(*) from ride_audit_events where ride_id=? and action='RIDE_CANCELLED'",Integer.class,ride.id())).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from ride_outbox where aggregate_id=? and event_type='RideCancelled'",Integer.class,ride.id())).isEqualTo(1);
    }
    @Test void concurrentCancellationHasOneWinnerAndNoLostOrDuplicateEvent()throws Exception{
        var ride=rides.create(passenger,request(),"pg-concurrent-cancel");
        var pool=Executors.newFixedThreadPool(2);
        try{
            var a=pool.submit(()->{try{rides.cancel(passenger,ride.id(),new CancelRequest("First",0L),"pg-concurrent-cancel");return true;}catch(IllegalStateException conflict){return false;}});
            var b=pool.submit(()->{try{rides.cancel(passenger,ride.id(),new CancelRequest("Second",0L),"pg-concurrent-cancel");return true;}catch(IllegalStateException conflict){return false;}});
            assertThat(java.util.List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }finally{pool.shutdownNow();}
        assertThat(db.queryForObject("select count(*) from ride_audit_events where ride_id=? and action='RIDE_CANCELLED'",Integer.class,ride.id())).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from ride_outbox where aggregate_id=? and event_type='RideCancelled'",Integer.class,ride.id())).isEqualTo(1);
    }
    @Test void malformedRideEventGoesToVersionedDeadLetterTopic()throws Exception{
        String marker="invalid-ride-event-"+UUID.randomUUID();
        kafka.send("ridex.ride.v1",UUID.randomUUID().toString(),marker).get(10,TimeUnit.SECONDS);
        var properties=new java.util.HashMap<String,Object>();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,embedded.getBrokersAsString());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG,"release4-dlq-"+UUID.randomUUID());
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        try(var consumer=new DefaultKafkaConsumerFactory<String,String>(properties).createConsumer()){
            consumer.subscribe(java.util.List.of("ridex.ride.v1.dlq.v1"));boolean found=false;
            for(int i=0;i<20&&!found;i++)for(var message:consumer.poll(Duration.ofSeconds(1)))if(marker.equals(message.value()))found=true;
            assertThat(found).isTrue();
        }
    }
}
