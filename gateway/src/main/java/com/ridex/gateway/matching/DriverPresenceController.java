package com.ridex.gateway.matching;

import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/drivers/me")
@PreAuthorize("hasRole('DRIVER')")
public class DriverPresenceController {
    private final DriverPresenceService presence;
    private final com.ridex.gateway.ride.RideRateLimiter limits;
    private final com.ridex.gateway.ride.RideCommandExecutor commands;
    public DriverPresenceController(DriverPresenceService presence,com.ridex.gateway.ride.RideRateLimiter limits,com.ridex.gateway.ride.RideCommandExecutor commands){this.presence=presence;this.limits=limits;this.commands=commands;}
    @PostMapping("/online") public DriverPresenceService.Presence online(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){
        UUID user=UUID.fromString(auth.getName());limits.check(user,"driver-online",10);
        return commands.execute(user,key,"POST","/api/v1/drivers/me/online",java.util.Map.of("version",version),DriverPresenceService.Presence.class,()->presence.online(user,correlation(),version));
    }
    @PostMapping("/offline") public DriverPresenceService.Presence offline(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){
        UUID user=UUID.fromString(auth.getName());limits.check(user,"driver-offline",10);
        return commands.execute(user,key,"POST","/api/v1/drivers/me/offline",java.util.Map.of("version",version),DriverPresenceService.Presence.class,()->presence.offline(user,correlation(),version));
    }
    @PostMapping("/location") public DriverPresenceService.Presence location(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version,@RequestBody DriverPresenceService.Position input){
        UUID user=UUID.fromString(auth.getName());limits.check(user,"driver-location",60);
        return commands.execute(user,key,"POST","/api/v1/drivers/me/location",java.util.Map.of("version",version,"position",input),DriverPresenceService.Presence.class,()->presence.location(user,input,correlation(),version));
    }
    @GetMapping("/availability") public DriverPresenceService.Presence get(Authentication auth){return presence.get(UUID.fromString(auth.getName()));}
    private String correlation(){String value=MDC.get("correlationId");return value==null?UUID.randomUUID().toString():value;}
}
