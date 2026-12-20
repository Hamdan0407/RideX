package com.ridex.gateway.ride;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="ridex.ride.publisher-enabled",havingValue="true",matchIfMissing=true)
public class RideDeliveryJob {
    private final RideOutboxPublisher publisher;
    public RideDeliveryJob(RideOutboxPublisher publisher){this.publisher=publisher;}
    @Scheduled(fixedDelayString="${ridex.ride.outbox-poll-ms:1000}")
    public void drain(){for(int i=0;i<50&&publisher.publishNext();i++){} }
}
