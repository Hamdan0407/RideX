package com.ridex.gateway.identity;

import jakarta.validation.constraints.*;
import java.util.UUID;

public final class IdentityModels {
    private IdentityModels() {}
    public record RegisterRequest(@Email String email, @Pattern(regexp="^[+0-9 ()-]{7,32}$") String phone,
                                  @NotBlank @Size(min=8,max=128) String password, @NotBlank @Size(max=120) String displayName) {}
    public record LoginRequest(@Email String email, String phone, @NotBlank String password) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}
    public record LogoutRequest(@NotBlank String refreshToken) {}
    public record UpdateProfileRequest(@NotBlank @Size(max=120) String displayName) {}
    public record AuthResponse(String accessToken, String refreshToken, String tokenType, long expiresInSeconds, UserView user) {}
    public record UserView(UUID id, String email, String phone, String role, String displayName, String status) {}
}
