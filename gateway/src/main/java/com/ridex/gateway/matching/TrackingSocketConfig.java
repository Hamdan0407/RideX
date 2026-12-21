package com.ridex.gateway.matching;

import com.ridex.gateway.identity.JwtService;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
public class TrackingSocketConfig implements WebSocketMessageBrokerConfigurer {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(TrackingSocketConfig.class);
    private final JwtService jwt;
    private final JdbcTemplate db;
    public TrackingSocketConfig(JwtService jwt,JdbcTemplate db){this.jwt=jwt;this.db=db;}
    @Override public void registerStompEndpoints(StompEndpointRegistry registry){registry.addEndpoint("/ws");}
    @Override public void configureMessageBroker(MessageBrokerRegistry registry){registry.enableSimpleBroker("/topic","/queue");}
    @Override public void configureClientInboundChannel(ChannelRegistration registration){registration.interceptors(new ChannelInterceptor(){
        @Override public Message<?> preSend(Message<?> message,MessageChannel channel){
            StompHeaderAccessor h=org.springframework.messaging.support.MessageHeaderAccessor.getAccessor(message,StompHeaderAccessor.class);
            if(h==null)throw new org.springframework.security.access.AccessDeniedException("WebSocket frame denied");
            log.debug("STOMP inbound command={} authenticated={}",h.getCommand(),h.getUser()!=null);
            if(h.getCommand()==StompCommand.CONNECT){
                String header=h.getFirstNativeHeader("Authorization");
                if(header==null||!header.startsWith("Bearer "))throw new org.springframework.security.access.AccessDeniedException("WebSocket authentication required");
                String token=header.substring(7),role=jwt.role(token);UUID user=jwt.subject(token);
                if(!List.of("PASSENGER","DRIVER").contains(role))throw new org.springframework.security.access.AccessDeniedException("WebSocket role denied");
                h.setUser(new UsernamePasswordAuthenticationToken(user.toString(),null,List.of(new SimpleGrantedAuthority("ROLE_"+role))));
            }else if(h.getCommand()==StompCommand.SUBSCRIBE){
                if(h.getUser()==null){log.warn("WebSocket subscription denied: missing principal");throw new org.springframework.security.access.AccessDeniedException("WebSocket authentication required");}
                String destination=h.getDestination(),user=h.getUser().getName();
                boolean passenger=h.getUser() instanceof UsernamePasswordAuthenticationToken a&&a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("ROLE_PASSENGER"));
                boolean driver=h.getUser() instanceof UsernamePasswordAuthenticationToken a&&a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("ROLE_DRIVER"));
                if(destination==null)throw new org.springframework.security.access.AccessDeniedException("WebSocket destination denied");
                try{
                    if(destination.startsWith("/topic/rides/")){
                        UUID ride=UUID.fromString(destination.substring("/topic/rides/".length()));
                        Integer allowed=passenger?db.queryForObject("select count(*) from rides where id=? and passenger_id=?",Integer.class,ride,UUID.fromString(user)):
                            driver?db.queryForObject("select count(*) from rides r join drivers d on d.id=r.driver_id where r.id=? and d.user_id=?",Integer.class,ride,UUID.fromString(user)):0;
                        if(allowed!=null&&allowed==1)return message;
                    }else if(destination.startsWith("/queue/drivers/")&&destination.endsWith("/offers")&&driver){
                        String id=destination.substring("/queue/drivers/".length(),destination.length()-"/offers".length());
                        Integer allowed=db.queryForObject("select count(*) from drivers where id=? and user_id=?",Integer.class,UUID.fromString(id),UUID.fromString(user));
                        if(allowed!=null&&allowed==1)return message;
                    }
                }catch(IllegalArgumentException ignored){}
                log.warn("WebSocket subscription denied: destination or ownership");
                throw new org.springframework.security.access.AccessDeniedException("WebSocket destination denied");
            }else if(h.getCommand()==StompCommand.SEND)throw new org.springframework.security.access.AccessDeniedException("Client messages denied");
            return message;
        }
    });}
}
