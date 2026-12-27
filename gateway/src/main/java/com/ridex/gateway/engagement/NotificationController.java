package com.ridex.gateway.engagement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    public record DeviceRequest(@NotBlank @Size(max=512) String token){}
    public record DeviceResult(boolean registered){}
    private final NotificationService notifications;
    private final DeviceTokens tokens;
    private final Release6Commands commands;
    private final EngagementRateLimiter limits;
    public NotificationController(NotificationService notifications,DeviceTokens tokens,Release6Commands commands,EngagementRateLimiter limits){this.notifications=notifications;this.tokens=tokens;this.commands=commands;this.limits=limits;}
    @GetMapping public List<NotificationService.NotificationView> list(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        UUID user=UUID.fromString(auth.getName());limits.check(user,"notifications-read",60);
        return notifications.list(user,page,size);
    }
    @PostMapping("/devices") public DeviceResult register(Authentication auth,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody DeviceRequest input){
        UUID actor=UUID.fromString(auth.getName());
        return commands.execute(actor,key,"POST /api/v1/notifications/devices",input,DeviceResult.class,()->{tokens.register(actor,input.token());return new DeviceResult(true);});
    }
    @PostMapping("/devices/revoke") public DeviceResult revoke(Authentication auth,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody DeviceRequest input){
        UUID actor=UUID.fromString(auth.getName());
        return commands.execute(actor,key,"POST /api/v1/notifications/devices/revoke",input,DeviceResult.class,()->{tokens.revoke(actor,input.token());return new DeviceResult(false);});
    }
}
