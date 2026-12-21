package com.ridex.gateway.engagement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/rides/{rideId}/ratings")
@PreAuthorize("hasAnyRole('PASSENGER','DRIVER')")
public class RatingController {
    public record RatingRequest(@Min(1) @Max(5) int score,@Size(max=1000) String comment){}
    private final RatingService ratings;
    private final Release6Commands commands;
    public RatingController(RatingService ratings,Release6Commands commands){this.ratings=ratings;this.commands=commands;}
    @PostMapping
    public RatingService.Rating submit(Authentication auth,@PathVariable UUID rideId,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody RatingRequest request){
        UUID actor=UUID.fromString(auth.getName());
        String role=auth.getAuthorities().iterator().next().getAuthority().replace("ROLE_","");
        String correlation=MDC.get("correlationId");
        if(correlation==null)correlation=UUID.randomUUID().toString();
        String finalCorrelation=correlation;
        return commands.execute(actor,key,"POST /api/v1/rides/"+rideId+"/ratings",request,RatingService.Rating.class,
            ()->ratings.submit(actor,role,rideId,request.score(),request.comment(),finalCorrelation));
    }
}
