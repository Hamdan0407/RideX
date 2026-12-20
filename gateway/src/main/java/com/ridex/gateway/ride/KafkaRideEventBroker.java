package com.ridex.gateway.ride;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class KafkaRideEventBroker implements RideEventBroker {
    private final KafkaTemplate<String,String> kafka;
    public KafkaRideEventBroker(KafkaTemplate<String,String> kafka){this.kafka=kafka;}
    public void publish(UUID eventId,String topic,String key,String payload)throws Exception{
        kafka.send(topic,key,payload).get(10,TimeUnit.SECONDS);
    }
}
