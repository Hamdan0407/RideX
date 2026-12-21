package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.ridex.gateway.engagement.NotificationSender;
import com.ridex.gateway.engagement.NotificationService;
import com.ridex.gateway.engagement.RazorpayOrderJob;
import com.ridex.gateway.engagement.RazorpayOrders;
import com.ridex.gateway.engagement.Release6Events;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class Release6ReliabilityTests {
    @Autowired JdbcTemplate db;
    @Autowired Release6Events events;
    @Autowired NotificationService notifications;
    @Autowired TransactionTemplate tx;
    @Autowired MeterRegistry metrics;
    @MockBean KafkaTemplate<String,String> kafka;
    @MockBean NotificationSender sender;
    @MockBean RazorpayOrders orders;
    @Test void outboxRetriesFiveTimesThenRemainsFailedWithError(){
        UUID payment=UUID.randomUUID();
        UUID event=events.enqueue("finance",payment,"PaymentInitiated","release6-retry",Map.of("paymentId",payment.toString(),"rideId",UUID.randomUUID().toString(),"status","PENDING","amountPaise",100));
        db.update("update release6_outbox set created_at=? where event_id=?",OffsetDateTime.parse("2020-01-01T00:00:00Z"),event);
        when(kafka.send(anyString(),anyString(),anyString())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        for(int i=1;i<=5;i++){
            assertThat(events.publishNext()).isTrue();
            assertThat(db.queryForObject("select retry_count from release6_outbox where event_id=?",Integer.class,event)).isEqualTo(i);
            db.update("update release6_outbox set next_attempt_at=? where event_id=?",OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1),event);
        }
        assertThat(db.queryForObject("select status from release6_outbox where event_id=?",String.class,event)).isEqualTo("FAILED");
        assertThat(db.queryForObject("select last_error from release6_outbox where event_id=?",String.class,event)).isNotBlank();
        assertThat(db.queryForObject("select count(*) from release6_outbox where event_id=? and status='PENDING'",Integer.class,event)).isZero();
    }
    @Test void notificationRetriesWithoutDeviceAndStopsAtFive(){
        UUID id=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into notifications(id,recipient_id,event_id,type,channel,status,created_at,updated_at) values(?,?,?,?,?,?,?,?)",
            id,UUID.randomUUID(),UUID.randomUUID(),"RideCompleted","FCM","PENDING",now,now);
        for(int i=1;i<=5;i++){
            assertThat(notifications.deliverNext()).isTrue();
            assertThat(db.queryForObject("select attempt_count from notifications where id=?",Integer.class,id)).isEqualTo(i);
            db.update("update notifications set next_attempt_at=? where id=?",OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1),id);
        }
        assertThat(db.queryForObject("select status from notifications where id=?",String.class,id)).isEqualTo("FAILED");
    }
    @Test void orderCreationRecoversAfterTransientProviderFailure(){
        UUID id=UUID.randomUUID(),ride=UUID.randomUUID(),passenger=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        // The worker acts only on pending finance rows; no provider credentials are used.
        UUID estimate=UUID.randomUUID();
        db.update("insert into rides(id,passenger_id,estimate_id,category,pickup_latitude,pickup_longitude,destination_latitude,destination_longitude,estimated_distance_meters,estimated_duration_seconds,estimated_total_paise,currency,pricing_version,estimate_breakdown_json,estimate_expires_at,status,created_at,updated_at) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            ride,passenger,estimate,"BIKE",13.0827,80.2707,13.0674,80.2376,1000,100,100,"INR","test","{}",now.plusMinutes(5),"RIDE_COMPLETED",now,now);
        db.update("insert into finance_payments(id,ride_id,passenger_id,method,status,amount_paise,currency,created_at,updated_at) values(?,?,?,?,?,?,?,?,?)",
            id,ride,passenger,"RAZORPAY","PENDING",100,"INR",now,now);
        db.update("insert into finance_payment_attempts(id,payment_id,status,created_at,updated_at) values(?,?,?,?,?)",id,id,"PENDING",now,now);
        db.update("update finance_payments set current_attempt_id=? where id=?",id,id);
        db.update("update finance_payments set created_at=? where id=?",OffsetDateTime.parse("2020-01-01T00:00:00Z"),id);
        when(orders.create(id,100)).thenThrow(new IllegalStateException("test outage")).thenReturn("order_recovered");
        RazorpayOrderJob job=new RazorpayOrderJob(db,tx,orders,metrics,events);
        assertThat(job.createNext()).isTrue();
        assertThat(db.queryForObject("select order_attempts from finance_payments where id=?",Integer.class,id)).isEqualTo(1);
        db.update("update finance_payments set order_next_attempt_at=? where id=?",now.minusSeconds(1),id);
        assertThat(job.createNext()).isTrue();
        assertThat(db.queryForObject("select provider_order_id from finance_payments where id=?",String.class,id)).isEqualTo("order_recovered");
    }
}
