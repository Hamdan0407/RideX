package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.ridex.gateway.engagement.Release6Events;
import com.ridex.gateway.engagement.PaymentService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_KAFKA_BOOTSTRAP",matches=".+")
@SpringBootTest(properties={
    "spring.datasource.url=${RIDEX_TEST_POSTGIS_URL}","spring.datasource.username=${RIDEX_TEST_POSTGIS_USER}",
    "spring.datasource.password=${RIDEX_TEST_POSTGIS_PASSWORD}","spring.datasource.driver-class-name=org.postgresql.Driver",
    "spring.kafka.bootstrap-servers=${RIDEX_TEST_KAFKA_BOOTSTRAP}","spring.kafka.consumer.auto-offset-reset=earliest",
    "ridex.release6.publisher-enabled=false","ridex.release6.consumer-enabled=true",
    "ridex.release6.notification-consumer-enabled=false","ridex.release6.notification-job-enabled=false",
    "ridex.ride.consumer-enabled=false","ridex.onboarding.consumer-enabled=false"})
class Release6PostgresKafkaTests {
    @Autowired JdbcTemplate db;
    @Autowired Release6Events events;
    @Autowired TransactionTemplate tx;
    @Autowired KafkaTemplate<String,String> kafka;
    @Autowired PaymentService payments;
    @Test void flywayRollbackConcurrentClaimAckRestartRecoveryAndDedup()throws Exception{
        assertThat(db.queryForObject("select count(*) from flyway_schema_history where version='14' and success=true",Integer.class)).isEqualTo(1);
        UUID payment=UUID.randomUUID();
        tx.execute(status->{events.enqueue("finance",payment,"PaymentInitiated","release6-rollback",Map.of("paymentId",payment.toString(),"rideId",UUID.randomUUID().toString(),"status","PENDING","amountPaise",20000));status.setRollbackOnly();return null;});
        assertThat(db.queryForObject("select count(*) from release6_outbox where aggregate_id=?",Integer.class,payment)).isZero();
        UUID eventId=events.enqueue("finance",payment,"PaymentInitiated","release6-broker",Map.of("paymentId",payment.toString(),"rideId",UUID.randomUUID().toString(),"status","PENDING","amountPaise",20000));
        db.update("update release6_outbox set created_at=? where event_id=?",OffsetDateTime.parse("2020-01-01T00:00:00Z"),eventId);
        db.update("update release6_outbox set claim_owner=?,claimed_until=now()-interval '1 second' where event_id=?",UUID.randomUUID(),eventId);
        var first=CompletableFuture.supplyAsync(()->events.publishNext());
        var second=CompletableFuture.supplyAsync(()->events.publishNext());
        first.get(20,TimeUnit.SECONDS);second.get(20,TimeUnit.SECONDS);
        assertThat(db.queryForObject("select status from release6_outbox where event_id=?",String.class,eventId)).isEqualTo("PUBLISHED");
        String payload=db.queryForObject("select payload from release6_outbox where event_id=?",String.class,eventId);
        kafka.send("ridex.finance.v1",payment.toString(),payload).get(10,TimeUnit.SECONDS);
        for(int i=0;i<100&&db.queryForObject("select count(*) from release6_event_receipts where event_id=?",Integer.class,eventId)==0;i++)Thread.sleep(100);
        assertThat(db.queryForObject("select count(*) from release6_event_receipts where event_id=?",Integer.class,eventId)).isEqualTo(1);
        var record=new ConsumerRecord<String,String>("ridex.finance.v1",0,0,payment.toString(),payload);
        var duplicate1=CompletableFuture.runAsync(()->{try{events.receive(record);}catch(Exception error){throw new RuntimeException(error);}});
        var duplicate2=CompletableFuture.runAsync(()->{try{events.receive(record);}catch(Exception error){throw new RuntimeException(error);}});
        duplicate1.get(20,TimeUnit.SECONDS);duplicate2.get(20,TimeUnit.SECONDS);
        assertThat(db.queryForObject("select count(*) from release6_event_inbox where event_id=?",Integer.class,eventId)).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from release6_event_receipts where event_id=?",Integer.class,eventId)).isEqualTo(1);
    }
    @Test void concurrentCashCollectionAndRefundReservationHaveOneFinancialEffect()throws Exception{
        UUID passenger=UUID.randomUUID(),user=UUID.randomUUID(),driver=UUID.randomUUID(),ride=UUID.randomUUID(),estimate=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Finance Race Driver","APPROVED",now,now);
        db.update("insert into rides(id,passenger_id,estimate_id,category,pickup_latitude,pickup_longitude,destination_latitude,destination_longitude,estimated_distance_meters,estimated_duration_seconds,estimated_total_paise,currency,pricing_version,estimate_breakdown_json,estimate_expires_at,status,created_at,updated_at,driver_id,final_total_paise) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            ride,passenger,estimate,"BIKE",13.0827,80.2707,13.0674,80.2376,1000,100,20000,"INR","fixture","{}",now.plusMinutes(5),"RIDE_COMPLETED",now,now,driver,20000);
        db.update("insert into finance_commission_rules(category,basis_points,updated_at) values('BIKE',2000,?) on conflict(category) do update set basis_points=excluded.basis_points,updated_at=excluded.updated_at",now);
        var payment=payments.create(passenger,ride,"CASH","release6-race");
        var first=CompletableFuture.supplyAsync(()->payments.cashCollected(user,payment.id(),0,"release6-race"));
        var second=CompletableFuture.supplyAsync(()->payments.cashCollected(user,payment.id(),0,"release6-race"));
        assertThat(first.get(20,TimeUnit.SECONDS).status()).isEqualTo("CAPTURED");
        assertThat(second.get(20,TimeUnit.SECONDS).status()).isEqualTo("CAPTURED");
        assertThat(db.queryForObject("select count(*) from finance_ledger_entries where payment_id=? and entry_type='CAPTURE'",Integer.class,payment.id())).isEqualTo(3);
        var refund1=CompletableFuture.supplyAsync(()->payments.refund(UUID.randomUUID(),"ADMIN",payment.id(),15000,"race refund","release6-race"));
        var refund2=CompletableFuture.supplyAsync(()->payments.refund(UUID.randomUUID(),"ADMIN",payment.id(),15000,"race refund","release6-race"));
        int succeeded=0;
        for(var task:java.util.List.of(refund1,refund2))try{task.get(20,TimeUnit.SECONDS);succeeded++;}catch(java.util.concurrent.ExecutionException expected){assertThat(expected.getCause()).isInstanceOf(IllegalStateException.class);}
        assertThat(succeeded).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from finance_refunds where payment_id=?",Integer.class,payment.id())).isEqualTo(1);
        assertThat(payments.reconcile().imbalance()).isZero();
    }
}
