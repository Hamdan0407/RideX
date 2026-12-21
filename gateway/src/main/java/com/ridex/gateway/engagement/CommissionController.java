package com.ridex.gateway.engagement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
@RequestMapping("/api/v1/finance/commissions")
@PreAuthorize("hasRole('ADMIN')")
public class CommissionController {
    public record Request(@Min(0) @Max(10000) int basisPoints,@NotBlank @Size(max=500) String reason){}
    private final CommissionConfiguration configuration;
    private final Release6Commands commands;
    public CommissionController(CommissionConfiguration configuration,Release6Commands commands){this.configuration=configuration;this.commands=commands;}
    @PostMapping("/{category}")
    public CommissionConfiguration.Rule configure(Authentication auth,@PathVariable String category,@RequestHeader("Idempotency-Key") String key,
        @RequestHeader("If-Match") long expectedVersion,@Valid @RequestBody Request input){
        UUID actor=UUID.fromString(auth.getName());String correlation=MDC.get("correlationId");
        if(correlation==null)correlation=UUID.randomUUID().toString();String finalCorrelation=correlation;
        return commands.execute(actor,key,"POST /api/v1/finance/commissions/"+category,java.util.Map.of("version",expectedVersion,"request",input),CommissionConfiguration.Rule.class,
            ()->configuration.configure(actor,"ADMIN",category,input.basisPoints(),expectedVersion,input.reason(),finalCorrelation));
    }
}
