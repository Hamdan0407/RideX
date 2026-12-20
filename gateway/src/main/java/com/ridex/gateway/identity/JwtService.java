package com.ridex.gateway.identity;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtService {
    private final SecretKey key; private final long ttl;
    public JwtService(@Value("${ridex.security.jwt-secret}") String secret,
                      @Value("${ridex.security.access-ttl-seconds:900}") long ttl) {
        if (secret.length() < 32) throw new IllegalArgumentException("JWT secret must be at least 32 characters");
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)); this.ttl = ttl;
    }
    public String issue(UUID id, String role) {
        Instant now = Instant.now();
        return Jwts.builder().subject(id.toString()).claim("role", role).issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttl))).signWith(key).compact();
    }
    public UUID subject(String token) { return UUID.fromString(Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload().getSubject()); }
    public String role(String token) { return (String) Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload().get("role"); }
    public long ttl() { return ttl; }
}
