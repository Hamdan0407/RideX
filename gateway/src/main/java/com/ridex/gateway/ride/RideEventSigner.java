package com.ridex.gateway.ride;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RideEventSigner {
    private final byte[] secret;
    private final ObjectMapper json;
    public RideEventSigner(@Value("${ridex.ride.event-signing-secret}") String key,ObjectMapper json){
        if(key.length()<32)throw new IllegalArgumentException("ride event secret must be at least 32 characters");
        secret=key.getBytes(StandardCharsets.UTF_8);this.json=json;
    }
    public String sign(JsonNode event){
        try {
            ObjectNode copy=event.deepCopy();copy.remove("signature");
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(json.writeValueAsBytes(copy)));
        }catch(Exception error){throw new IllegalStateException("ride event signing failed",error);}
    }
    public boolean valid(JsonNode event){
        if(event==null||!event.isObject()||!event.path("signature").asText().matches("[0-9a-f]{64}"))return false;
        return MessageDigest.isEqual(event.path("signature").asText().getBytes(StandardCharsets.US_ASCII),
            sign(event).getBytes(StandardCharsets.US_ASCII));
    }
}
