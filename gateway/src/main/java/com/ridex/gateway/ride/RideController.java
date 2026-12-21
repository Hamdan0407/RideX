package com.ridex.gateway.ride;

import com.ridex.gateway.ride.RideModels.*;
import jakarta.validation.Valid;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/rides")
public class RideController {
    private final RideService rides;
    private final PricingService pricing;
    private final RideCommandExecutor commands;
    private final RideRateLimiter limits;
    public RideController(RideService rides,PricingService pricing,RideCommandExecutor commands,RideRateLimiter limits){this.rides=rides;this.pricing=pricing;this.commands=commands;this.limits=limits;}
    @PostMapping("/estimate")
    public EstimateView estimate(Authentication auth,@Valid @RequestBody EstimateRequest request){UUID actor=UUID.fromString(auth.getName());limits.check(actor,"estimate",30);return pricing.quote(actor,request);}
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RideView create(Authentication auth,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody RideRequest request){
        UUID actor=UUID.fromString(auth.getName());
        limits.check(actor,"create",10);
        return commands.execute(actor,key,"POST","/api/v1/rides",request,RideView.class,()->rides.create(actor,request,correlation()));
    }
    @GetMapping("/{id}")
    public RideView get(Authentication auth,@PathVariable UUID id){UUID actor=UUID.fromString(auth.getName());limits.check(actor,"get",60);return rides.get(actor,id,admin(auth));}
    @GetMapping("/{id}/timeline")
    public Page<AuditView> timeline(Authentication auth,@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        UUID actor=UUID.fromString(auth.getName());limits.check(actor,"timeline",60);return rides.timeline(actor,id,admin(auth),page,size);
    }
    @GetMapping("/{id}/driver")
    public RideService.AssignedDriver assignedDriver(Authentication auth,@PathVariable UUID id){return rides.assignedDriver(UUID.fromString(auth.getName()),id);}
    @GetMapping("/{id}/tracking")
    public RideService.Tracking tracking(Authentication auth,@PathVariable UUID id){return rides.tracking(UUID.fromString(auth.getName()),id);}
    @GetMapping
    public Page<RideView> history(Authentication auth,@RequestParam(required=false) String status,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="createdAt,desc") String sort){
        if(admin(auth))throw new IllegalArgumentException("admin ride search is not available in this increment");
        UUID actor=UUID.fromString(auth.getName());limits.check(actor,"history",60);
        return rides.history(actor,status,page,size,sort);
    }
    @PostMapping("/{id}/cancel")
    public RideView cancel(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody CancelRequest request){
        UUID actor=UUID.fromString(auth.getName());
        limits.check(actor,"cancel",10);
        return commands.execute(actor,key,"POST","/api/v1/rides/"+id+"/cancel",request,RideView.class,()->rides.cancel(actor,id,request,correlation()));
    }
    private String correlation(){String value=MDC.get("correlationId");return value==null?UUID.randomUUID().toString():value;}
    private boolean admin(Authentication auth){return auth.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_ADMIN"));}
}
