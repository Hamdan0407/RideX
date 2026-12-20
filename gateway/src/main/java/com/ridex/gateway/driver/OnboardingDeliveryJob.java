package com.ridex.gateway.driver;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="ridex.onboarding.publisher-enabled",havingValue="true",matchIfMissing=true)
public class OnboardingDeliveryJob {
    private final OnboardingOutboxPublisher publisher;
    public OnboardingDeliveryJob(OnboardingOutboxPublisher publisher) { this.publisher = publisher; }
    @Scheduled(fixedDelayString = "${ridex.onboarding.outbox-poll-ms:1000}")
    public void drain() { for (int i=0;i<50 && publisher.publishNext();i++) { } }
}
