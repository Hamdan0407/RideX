package com.ridex.gateway.identity;

import com.ridex.gateway.identity.IdentityModels.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets; import java.security.MessageDigest; import java.time.OffsetDateTime; import java.util.*;

@Service
public class IdentityService {
    private final JdbcTemplate db; private final Argon2PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8(); private final JwtService jwt;
    public IdentityService(JdbcTemplate db, JwtService jwt) { this.db=db; this.jwt=jwt; }
    public AuthResponse register(RegisterRequest r, String correlation) {
        if ((r.email()==null || r.email().isBlank()) && (r.phone()==null || r.phone().isBlank())) throw new IllegalArgumentException("email or phone is required");
        UUID id=UUID.randomUUID(); OffsetDateTime now=OffsetDateTime.now();
        try { db.update("insert into users(id,email,phone,password_hash,role,display_name,status,created_at,updated_at) values(?,?,?,?,?,?,?,?,?)", id,r.email(),r.phone(),encoder.encode(r.password()),"PASSENGER",r.displayName(),"ACTIVE",now,now); }
        catch (DuplicateKeyException e) { throw new ConflictException("email or phone already registered"); }
        audit(id,"USER_REGISTERED","SUCCESS",correlation); return issue(id,r.email(),r.phone(),r.displayName());
    }
    public AuthResponse login(LoginRequest r, String correlation) {
        var rows=db.query("select id,email,phone,password_hash,role,display_name,status from users where (email=? and ? is not null) or (phone=? and ? is not null)",
                (x,n)->new UserRow(UUID.fromString(x.getString("id")),x.getString("email"),x.getString("phone"),x.getString("password_hash"),x.getString("role"),x.getString("display_name"),x.getString("status")),r.email(),r.email(),r.phone(),r.phone());
        if(rows.isEmpty() || !encoder.matches(r.password(),rows.get(0).hash) || !"ACTIVE".equals(rows.get(0).status)) throw new UnauthorizedException("invalid credentials");
        UserRow u=rows.get(0); audit(u.id,"LOGIN","SUCCESS",correlation); return issue(u.id,u.email,u.phone,u.name);
    }
    public AuthResponse refresh(String raw,String correlation) { String hash=hash(raw); var rows=db.query("select u.id,u.email,u.phone,u.display_name,u.status,u.role from refresh_tokens t join users u on u.id=t.user_id where t.token_hash=? and t.revoked_at is null and t.expires_at>?",(x,n)->new UserRow(UUID.fromString(x.getString("id")),x.getString("email"),x.getString("phone"),null,x.getString("role"),x.getString("display_name"),x.getString("status")),hash,OffsetDateTime.now()); if(rows.isEmpty()) throw new UnauthorizedException("invalid refresh token"); db.update("update refresh_tokens set revoked_at=? where token_hash=?",OffsetDateTime.now(),hash); UserRow u=rows.get(0); audit(u.id,"TOKEN_REFRESH","SUCCESS",correlation); return issue(u.id,u.email,u.phone,u.name); }
    public void logout(String raw,String correlation) { db.update("update refresh_tokens set revoked_at=? where token_hash=? and revoked_at is null",OffsetDateTime.now(),hash(raw)); audit(null,"LOGOUT","SUCCESS",correlation); }
    public UserView profile(UUID id) { return db.queryForObject("select id,email,phone,role,display_name,status from users where id=?",(x,n)->new UserView(UUID.fromString(x.getString("id")),x.getString("email"),x.getString("phone"),x.getString("role"),x.getString("display_name"),x.getString("status")),id); }
    public UserView update(UUID id, UpdateProfileRequest r,String correlation) { db.update("update users set display_name=?,updated_at=?,version=version+1 where id=?",r.displayName(),OffsetDateTime.now(),id); audit(id,"PROFILE_UPDATED","SUCCESS",correlation); return profile(id); }
    private AuthResponse issue(UUID id,String email,String phone,String name) { String refresh=UUID.randomUUID()+"."+UUID.randomUUID(); db.update("insert into refresh_tokens(id,user_id,token_hash,expires_at,created_at) values(?,?,?,?,?)",UUID.randomUUID(),id,hash(refresh),OffsetDateTime.now().plusDays(30),OffsetDateTime.now()); return new AuthResponse(jwt.issue(id,"PASSENGER"),refresh,"Bearer",jwt.ttl(),new UserView(id,email,phone,"PASSENGER",name,"ACTIVE")); }
    private String hash(String v) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8))); } catch(Exception e){throw new IllegalStateException(e);} }
    private void audit(UUID id,String action,String outcome,String c){db.update("insert into audit_events(id,actor_id,action,outcome,correlation_id,created_at) values(?,?,?,?,?,?)",UUID.randomUUID(),id,action,outcome,c,OffsetDateTime.now());}
    private record UserRow(UUID id,String email,String phone,String hash,String role,String name,String status){}
    public static class ConflictException extends RuntimeException { public ConflictException(String m){super(m);} }
    public static class UnauthorizedException extends RuntimeException { public UnauthorizedException(String m){super(m);} }
}
