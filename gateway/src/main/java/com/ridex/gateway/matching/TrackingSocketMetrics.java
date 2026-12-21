package com.ridex.gateway.matching;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

@Component
public class TrackingSocketMetrics {
    private final MeterRegistry metrics;
    public TrackingSocketMetrics(MeterRegistry metrics){this.metrics=metrics;}
    @EventListener public void connected(SessionConnectEvent event){metrics.counter("ridex.websocket.connections", "result","attempted").increment();}
    @EventListener public void disconnected(SessionDisconnectEvent event){metrics.counter("ridex.websocket.connections", "result","disconnected").increment();}
}
