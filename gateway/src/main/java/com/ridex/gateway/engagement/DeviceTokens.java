package com.ridex.gateway.engagement;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceTokens {
    private final JdbcTemplate db;
    private final byte[] key;
    private final SecureRandom random=new SecureRandom();
    public DeviceTokens(JdbcTemplate db,@Value("${ridex.release6.notification-token-key}") String secret){
        if(secret.length()<32)throw new IllegalArgumentException("notification token key must be at least 32 characters");
        this.db=db;this.key=digest(secret.getBytes(StandardCharsets.UTF_8));
    }
    private byte[] digest(byte[] bytes){
        try{return MessageDigest.getInstance("SHA-256").digest(bytes);}catch(Exception error){throw new IllegalStateException("hashing unavailable",error);}
    }
    public String hash(String token){return HexFormat.of().formatHex(digest(token.getBytes(StandardCharsets.UTF_8)));}
    public String encrypt(String token){
        try{
            byte[] iv=new byte[12];random.nextBytes(iv);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
            byte[] output=cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            byte[] all=Arrays.copyOf(iv,iv.length+output.length);System.arraycopy(output,0,all,iv.length,output.length);
            return Base64.getEncoder().encodeToString(all);
        }catch(Exception error){throw new IllegalStateException("token encryption failed",error);}
    }
    public String decrypt(String encoded){
        try{
            byte[] all=Base64.getDecoder().decode(encoded),iv=Arrays.copyOfRange(all,0,12);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
            return new String(cipher.doFinal(all,12,all.length-12),StandardCharsets.UTF_8);
        }catch(Exception error){throw new IllegalStateException("token decryption failed",error);}
    }
    @Transactional
    public void register(UUID user,String token){
        if(token==null||token.isBlank()||token.length()>512)throw new IllegalArgumentException("invalid device token");
        String hash=hash(token);
        var rows=db.queryForList("select user_id from notification_devices where token_hash=? for update",hash);
        if(rows.isEmpty())db.update("insert into notification_devices(id,user_id,token_hash,token_ciphertext,created_at) values(?,?,?,?,?)",
            UUID.randomUUID(),user,hash,encrypt(token),OffsetDateTime.now(ZoneOffset.UTC));
        else if(user.equals(rows.get(0).get("user_id")))db.update("update notification_devices set revoked_at=null where token_hash=?",hash);
        else throw new IllegalStateException("device token belongs to another account");
        audit(user,"REGISTERED");
    }
    @Transactional
    public void revoke(UUID user,String token){
        int changed=db.update("update notification_devices set revoked_at=? where user_id=? and token_hash=? and revoked_at is null",OffsetDateTime.now(ZoneOffset.UTC),user,hash(token));
        if(changed==1)audit(user,"REVOKED");
    }
    private void audit(UUID user,String action){
        String correlation=org.slf4j.MDC.get("correlationId");
        if(correlation==null)correlation=UUID.randomUUID().toString();
        db.update("insert into notification_device_audit(id,user_id,action,correlation_id,created_at) values(?,?,?,?,?)",
            UUID.randomUUID(),user,action,correlation,OffsetDateTime.now(ZoneOffset.UTC));
    }
    public List<String> active(UUID user){return db.query("select token_ciphertext from notification_devices where user_id=? and revoked_at is null",(r,n)->decrypt(r.getString(1)),user);}
}
