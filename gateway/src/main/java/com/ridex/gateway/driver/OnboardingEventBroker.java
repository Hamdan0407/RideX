package com.ridex.gateway.driver;

import java.util.UUID;

public interface OnboardingEventBroker {
    /** Returns only after broker acknowledgement; throws when publication fails. */
    void publish(UUID eventId, String topic, String partitionKey, String payload) throws Exception;
}
