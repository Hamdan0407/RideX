package com.ridex.gateway.ride;

import java.util.UUID;

public interface RideEventBroker {
    /** Completes only after a broker acknowledgement. */
    void publish(UUID eventId,String topic,String key,String payload) throws Exception;
}
