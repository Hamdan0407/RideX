package com.ridex.gateway.identity;
import com.ridex.gateway.identity.IdentityModels.*; import jakarta.validation.Valid; import org.slf4j.MDC; import org.springframework.security.core.annotation.AuthenticationPrincipal; import org.springframework.security.core.userdetails.User; import org.springframework.web.bind.annotation.*; import java.util.UUID;
@RestController @RequestMapping("/api/v1")
public class IdentityController {
 private final IdentityService service; public IdentityController(IdentityService service){this.service=service;}
 private String c(){return MDC.get("correlationId");}
 @PostMapping("/auth/register") public AuthResponse register(@Valid @RequestBody RegisterRequest r){return service.register(r,c());}
 @PostMapping("/auth/login") public AuthResponse login(@Valid @RequestBody LoginRequest r){return service.login(r,c());}
 @PostMapping("/auth/refresh") public AuthResponse refresh(@Valid @RequestBody RefreshRequest r){return service.refresh(r.refreshToken(),c());}
 @PostMapping("/auth/logout") public void logout(@Valid @RequestBody LogoutRequest r){service.logout(r.refreshToken(),c());}
 @GetMapping("/users/me") public UserView me(@AuthenticationPrincipal User user){return service.profile(UUID.fromString(user.getUsername()));}
 @PutMapping("/users/me") public UserView update(@AuthenticationPrincipal User user,@Valid @RequestBody UpdateProfileRequest r){return service.update(UUID.fromString(user.getUsername()),r,c());}
}
