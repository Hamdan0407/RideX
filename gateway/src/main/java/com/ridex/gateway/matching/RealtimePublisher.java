package com.ridex.gateway.matching;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class RealtimePublisher {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(RealtimePublisher.class);
    private final SimpMessagingTemplate socket;
    private final JdbcTemplate db;
    private final MeterRegistry metrics;
    public RealtimePublisher(SimpMessagingTemplate socket,JdbcTemplate db,MeterRegistry metrics){this.socket=socket;this.db=db;this.metrics=metrics;}
    public void ride(UUID rideId,String status){afterCommit(()->send("/topic/rides/"+rideId,Map.of("rideId",rideId,"status",status)));}
    public void offer(UUID driverId,UUID rideId,UUID offerId){afterCommit(()->send("/queue/drivers/"+driverId+"/offers",Map.of("rideId",rideId,"offerId",offerId)));}
    public void location(UUID driverId,DriverPresenceService.Position point){
        afterCommit(()->{
            var active=db.queryForList("select id from rides where driver_id=? and status in ('DRIVER_ASSIGNED','DRIVER_ARRIVING','DRIVER_WAITING','RIDE_STARTED')",UUID.class,driverId);
            for(UUID ride:active)send("/topic/rides/"+ride,Map.of("rideId",ride,"latitude",point.latitude(),"longitude",point.longitude(),"locationAt",point.observedAt().toString()));
        });
    }
    private void send(String destination,Object data){socket.convertAndSend(destination,data);metrics.counter("ridex.websocket.delivery", "destination",destination.startsWith("/topic")?"ride":"offer").increment();}
    private void afterCommit(Runnable task){TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){try{task.run();}catch(RuntimeException failure){metrics.counter("ridex.websocket.delivery.failures").increment();log.warn("Real-time delivery failed type={}",failure.getClass().getSimpleName());}}});}
}
