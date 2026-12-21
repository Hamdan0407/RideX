package com.ridex.gateway.matching;

import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/drivers/me/offers")
@PreAuthorize("hasRole('DRIVER')")
public class MatchingController {
    private final MatchingService matching;
    private final com.ridex.gateway.ride.RideCommandExecutor commands;
    public MatchingController(MatchingService matching,com.ridex.gateway.ride.RideCommandExecutor commands){this.matching=matching;this.commands=commands;}
    @GetMapping public List<MatchingService.Offer> offers(Authentication auth){return matching.offers(UUID.fromString(auth.getName()));}
    @GetMapping("/{id}") public MatchingService.Offer offer(Authentication auth,@PathVariable UUID id){return matching.offer(UUID.fromString(auth.getName()),id);}
    @PostMapping("/{id}/accept") public MatchingService.Assignment accept(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){
        UUID user=UUID.fromString(auth.getName());
        return commands.execute(user,key,"POST","/api/v1/drivers/me/offers/"+id+"/accept",java.util.Map.of("version",version),MatchingService.Assignment.class,()->matching.accept(user,id,version));
    }
    @PostMapping("/{id}/reject") public MatchingService.Offer reject(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){
        UUID user=UUID.fromString(auth.getName());
        return commands.execute(user,key,"POST","/api/v1/drivers/me/offers/"+id+"/reject",java.util.Map.of("version",version),MatchingService.Offer.class,()->matching.reject(user,id,version));
    }
}
