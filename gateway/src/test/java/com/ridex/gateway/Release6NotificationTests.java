package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

import com.ridex.gateway.engagement.DeviceTokens;
import com.ridex.gateway.engagement.NotificationSender;
import com.ridex.gateway.engagement.NotificationService;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class Release6NotificationTests {
    @Autowired JdbcTemplate db;
    @Autowired DeviceTokens tokens;
    @Autowired NotificationService notifications;
    @Autowired PricingConfiguration prices;
    @Autowired RideService rides;
    @MockBean NotificationSender sender;
    @Test void signedRideEventCreatesOneOwnedNotificationAndRetriesAreSafe()throws Exception{
        UUID passenger=UUID.randomUUID();
        String device="test-device-token-"+UUID.randomUUID();
        tokens.register(passenger,device);
        assertThat(tokens.active(passenger)).containsExactly(device);
        String ciphertext=db.queryForObject("select token_ciphertext from notification_devices where user_id=?",String.class,passenger);
        assertThat(ciphertext).doesNotContain(device);
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"notification fixture","release6-notification");
        var ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"release6-notification");
        String payload=db.queryForObject("select payload from ride_outbox where aggregate_id=? and event_type='RideRequested'",String.class,ride.id());
        var record=new ConsumerRecord<String,String>("ridex.ride.v1",0,0,ride.id().toString(),payload);
        notifications.fromEvent(record);notifications.fromEvent(record);
        assertThat(notifications.list(passenger,0,20)).hasSize(1);
        assertThat(notifications.list(UUID.randomUUID(),0,20)).isEmpty();
        assertThat(notifications.deliverNext()).isTrue();
        assertThat(notifications.list(passenger,0,20).get(0).status()).isEqualTo("SENT");
        verify(sender).send(eq(device),eq("RideRequested"),any(UUID.class));
        assertThatThrownBy(()->notifications.fromEvent(new ConsumerRecord<>("ridex.ride.v1",0,1,ride.id().toString(),payload.replace("RideRequested","RideCompleted"))))
            .isInstanceOf(IllegalArgumentException.class);
        tokens.revoke(passenger,device);
        assertThat(tokens.active(passenger)).isEmpty();
        assertThat(db.queryForObject("select count(*) from notification_device_audit where user_id=?",Integer.class,passenger)).isEqualTo(2);
    }
}
