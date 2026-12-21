package com.ridex.gateway.engagement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {
    public record CreateRequest(@NotNull UUID rideId,@NotBlank String method){}
    public record RefundRequest(@Positive long amountPaise,@NotBlank @Size(max=500) String reason){}
    public record CashSettlement(@NotBlank String reference){}
    public record PayoutSettlement(@NotBlank String reference){}
    private final PaymentService payments;
    private final Release6Commands commands;
    public PaymentController(PaymentService payments,Release6Commands commands){this.payments=payments;this.commands=commands;}
    @PostMapping
    @PreAuthorize("hasRole('PASSENGER')")
    public PaymentService.Payment create(Authentication auth,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody CreateRequest input){
        UUID actor=UUID.fromString(auth.getName());String correlation=correlation();
        return commands.execute(actor,key,"POST /api/v1/payments",input,PaymentService.Payment.class,
            ()->payments.create(actor,input.rideId(),input.method(),correlation));
    }
    @GetMapping("/{id}")
    @PreAuthorize("hasRole('PASSENGER')")
    public PaymentService.Payment get(Authentication auth,@PathVariable UUID id){return payments.get(UUID.fromString(auth.getName()),id);}
    @PostMapping("/{id}/retry")
    @PreAuthorize("hasRole('PASSENGER')")
    public PaymentService.Payment retry(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){
        UUID actor=UUID.fromString(auth.getName());String correlation=correlation();
        return commands.execute(actor,key,"POST /api/v1/payments/"+id+"/retry",version,PaymentService.Payment.class,
            ()->payments.retry(actor,id,version,correlation));
    }
    @PostMapping("/{id}/cash-collected")
    @PreAuthorize("hasRole('DRIVER')")
    public PaymentService.Payment cashCollected(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestHeader("If-Match") long version){
        UUID actor=UUID.fromString(auth.getName());String correlation=correlation();
        return commands.execute(actor,key,"POST /api/v1/payments/"+id+"/cash-collected",version,PaymentService.Payment.class,
            ()->payments.cashCollected(actor,id,version,correlation));
    }
    @PostMapping("/{id}/refunds")
    @PreAuthorize("hasAnyRole('ADMIN','SUPPORT_AGENT')")
    public PaymentService.Refund refund(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody RefundRequest input){
        UUID actor=UUID.fromString(auth.getName());String correlation=correlation();
        String role=auth.getAuthorities().iterator().next().getAuthority().replace("ROLE_","");
        return commands.execute(actor,key,"POST /api/v1/payments/"+id+"/refunds",input,PaymentService.Refund.class,
            ()->payments.refund(actor,role,id,input.amountPaise(),input.reason(),correlation));
    }
    @PostMapping("/{id}/refunds/{refundId}/settle-cash")
    @PreAuthorize("hasAnyRole('ADMIN','SUPPORT_AGENT')")
    public PaymentService.Refund settleCashRefund(Authentication auth,@PathVariable UUID id,@PathVariable UUID refundId,
        @RequestHeader("Idempotency-Key") String key,@Valid @RequestBody CashSettlement input){
        UUID actor=UUID.fromString(auth.getName());String correlation=correlation();
        String role=auth.getAuthorities().iterator().next().getAuthority().replace("ROLE_","");
        return commands.execute(actor,key,"POST /api/v1/payments/"+id+"/refunds/"+refundId+"/settle-cash",input,PaymentService.Refund.class,
            ()->payments.settleCashRefund(actor,role,id,refundId,input.reference(),correlation));
    }
    @PostMapping("/{id}/payouts/settle")
    @PreAuthorize("hasRole('ADMIN')")
    public PaymentService.Payout settlePayout(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody PayoutSettlement input){
        UUID actor=UUID.fromString(auth.getName());String correlation=correlation();
        return commands.execute(actor,key,"POST /api/v1/payments/"+id+"/payouts/settle",input,PaymentService.Payout.class,
            ()->payments.settlePayout(actor,"ADMIN",id,input.reference(),correlation));
    }
    @PostMapping("/callbacks/razorpay")
    public PaymentService.Payment razorpayWebhook(@RequestHeader("X-Razorpay-Signature") String signature,
        @RequestHeader("X-Razorpay-Event-Id") String eventId,@RequestBody String rawBody){
        return payments.razorpayWebhook(rawBody,signature,eventId,correlation());
    }
    private String correlation(){String value=MDC.get("correlationId");return value==null?UUID.randomUUID().toString():value;}
}
