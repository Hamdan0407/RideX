package com.ridex.gateway.driver;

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

/** Authenticates the Release 3 event producer independently of an untrusted envelope claim. */
@Component
public class OnboardingEventSigner {
    private final byte[] secret;
    private final ObjectMapper mapper;
    public OnboardingEventSigner(@Value("${ridex.onboarding.event-signing-secret}") String value,ObjectMapper mapper) {
        if(value.length()<32)throw new IllegalArgumentException("event signing secret must be at least 32 characters");
        this.secret=value.getBytes(StandardCharsets.UTF_8);this.mapper=mapper;
    }
    public String sign(JsonNode value) {
        try {
            ObjectNode copy=value.deepCopy();copy.remove("signature");
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(mapper.writeValueAsBytes(copy)));
        } catch(Exception error){throw new IllegalStateException("event signature failed",error);}
    }
    public boolean valid(JsonNode value) {
        if(value==null||!value.isObject())return false;
        String provided=value.path("signature").asText();
        if(!provided.matches("[0-9a-f]{64}"))return false;
        return MessageDigest.isEqual(provided.getBytes(StandardCharsets.US_ASCII),sign(value).getBytes(StandardCharsets.US_ASCII));
    }
}
