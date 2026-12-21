package com.ridex.gateway.matching;

import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/drivers/me/rides")
@PreAuthorize("hasRole('DRIVER')")
public class TripController {
    public record CancelReason(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=500) String reason){}
    private final TripService trips;
    private final com.ridex.gateway.ride.RideCommandExecutor commands;
    public TripController(TripService trips,com.ridex.gateway.ride.RideCommandExecutor commands){this.trips=trips;this.commands=commands;}
    @PostMapping("/{id}/arrive") public TripService.TripState arrive(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){return run(auth,id,"arrive",key,version,()->trips.arrive(UUID.fromString(auth.getName()),id,version));}
    @PostMapping("/{id}/start") public TripService.TripState start(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){return run(auth,id,"start",key,version,()->trips.start(UUID.fromString(auth.getName()),id,version));}
    @PostMapping("/{id}/complete") public TripService.TripState complete(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){return run(auth,id,"complete",key,version,()->trips.complete(UUID.fromString(auth.getName()),id,version));}
    @PostMapping("/{id}/cancel") public TripService.TripState cancel(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version,@jakarta.validation.Valid @RequestBody CancelReason input){return commands.execute(UUID.fromString(auth.getName()),key,"POST","/api/v1/drivers/me/rides/"+id+"/cancel",java.util.Map.of("version",version,"reason",input.reason()),TripService.TripState.class,()->trips.cancel(UUID.fromString(auth.getName()),id,version,input.reason()));}
    private TripService.TripState run(Authentication auth,UUID id,String action,String key,long version,java.util.function.Supplier<TripService.TripState> work){return commands.execute(UUID.fromString(auth.getName()),key,"POST","/api/v1/drivers/me/rides/"+id+"/"+action,java.util.Map.of("version",version),TripService.TripState.class,work);}
}
