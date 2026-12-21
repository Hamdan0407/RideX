package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.ridex.gateway.identity.JwtService;
import com.ridex.gateway.matching.RealtimePublisher;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.lang.reflect.Type;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties="logging.level.com.ridex.gateway.matching.TrackingSocketConfig=DEBUG")
class Release5WebSocketTests {
    @LocalServerPort int port;
    @Autowired JwtService jwt;
    @Autowired RideService rides;
    @Autowired PricingConfiguration pricing;
    @Autowired RealtimePublisher realtime;
    @Autowired TransactionTemplate transactions;
    @Test void ownedRideReceivesCommittedStatusUpdate()throws Exception{
        UUID passenger=UUID.randomUUID();
        pricing.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"websocket fixture","ws-test");
        UUID ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"ws-test").id();
        var client=new WebSocketStompClient(new StandardWebSocketClient());
        var scheduler=new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.initialize();
        client.setTaskScheduler(scheduler);
        client.setMessageConverter(new MappingJackson2MessageConverter());
        StompHeaders connect=new StompHeaders();connect.add("Authorization","Bearer "+jwt.issue(passenger,"PASSENGER"));
        AtomicReference<Throwable> socketError=new AtomicReference<>();
        var session=client.connectAsync("ws://localhost:"+port+"/ws",new org.springframework.web.socket.WebSocketHttpHeaders(),connect,new StompSessionHandlerAdapter(){
            @Override public void handleTransportError(StompSession session,Throwable error){socketError.set(error);}
            @Override public void handleFrame(StompHeaders headers,Object payload){socketError.set(new IllegalStateException("STOMP frame "+headers.getFirst("message")+" "+payload));}
            @Override public void handleException(StompSession session,StompCommand command,StompHeaders headers,byte[] payload,Throwable exception){socketError.set(exception);}
        }).get(10,TimeUnit.SECONDS);
        session.setAutoReceipt(true);
        CountDownLatch delivered=new CountDownLatch(1);AtomicReference<String> body=new AtomicReference<>();
        try{
            var subscription=session.subscribe("/topic/rides/"+ride,new StompFrameHandler(){
                @Override public Type getPayloadType(StompHeaders headers){return java.util.Map.class;}
                @Override public void handleFrame(StompHeaders headers,Object payload){body.set(payload.toString());delivered.countDown();}
            });
            Thread.sleep(1000);
            assertThat(socketError.get()).isNull();
            transactions.executeWithoutResult(status->realtime.ride(ride,"DRIVER_ASSIGNED"));
            assertThat(delivered.await(5,TimeUnit.SECONDS)).describedAs("socket error="+socketError.get()).isTrue();
            assertThat(body.get()).contains(ride.toString()).contains("DRIVER_ASSIGNED");
        }finally{session.disconnect();client.stop();scheduler.shutdown();}
    }
    @Test void unrelatedPassengerCannotSubscribeToRide()throws Exception{
        UUID passenger=UUID.randomUUID(),other=UUID.randomUUID();
        pricing.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"websocket deny fixture","ws-test");
        UUID ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"ws-test").id();
        var client=new WebSocketStompClient(new StandardWebSocketClient());client.setMessageConverter(new MappingJackson2MessageConverter());
        StompHeaders connect=new StompHeaders();connect.add("Authorization","Bearer "+jwt.issue(other,"PASSENGER"));
        var session=client.connectAsync("ws://localhost:"+port+"/ws",new org.springframework.web.socket.WebSocketHttpHeaders(),connect,new StompSessionHandlerAdapter(){}).get(10,TimeUnit.SECONDS);
        CountDownLatch leaked=new CountDownLatch(1);
        try{
            session.subscribe("/topic/rides/"+ride,new StompFrameHandler(){
                @Override public Type getPayloadType(StompHeaders headers){return java.util.Map.class;}
                @Override public void handleFrame(StompHeaders headers,Object payload){leaked.countDown();}
            });
            Thread.sleep(500);
            transactions.executeWithoutResult(status->realtime.ride(ride,"DRIVER_ASSIGNED"));
            assertThat(leaked.await(2,TimeUnit.SECONDS)).isFalse();
        }finally{if(session.isConnected())session.disconnect();client.stop();}
    }
}
