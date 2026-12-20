package com.ridex.gateway.driver;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class KafkaOnboardingBroker implements OnboardingEventBroker {
    private final KafkaTemplate<String,String> kafka;
    public KafkaOnboardingBroker(KafkaTemplate<String,String> kafka) { this.kafka = kafka; }
    @Override public void publish(UUID eventId,String topic,String partitionKey,String payload) throws Exception {
        kafka.send(topic,partitionKey,payload).get(10,TimeUnit.SECONDS);
    }
}
