package com.ridex.gateway.engagement;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class RazorpayRefunds {
    private final String keyId,keySecret;
    private final RestClient client=RestClient.builder().baseUrl("https://api.razorpay.com/v1").requestFactory(requestFactory()).build();
    private static org.springframework.http.client.SimpleClientHttpRequestFactory requestFactory(){
        var factory=new org.springframework.http.client.SimpleClientHttpRequestFactory();factory.setConnectTimeout(2000);factory.setReadTimeout(5000);return factory;
    }
    public RazorpayRefunds(@Value("${ridex.release6.razorpay-key-id:}") String keyId,
        @Value("${ridex.release6.razorpay-key-secret:}") String keySecret){this.keyId=keyId;this.keySecret=keySecret;}
    public String request(UUID refundId,String providerPaymentId,long amountPaise){
        if(keyId.isBlank()||keySecret.isBlank())throw new IllegalStateException("Razorpay credentials are not configured");
        @SuppressWarnings("unchecked") Map<String,Object> response=client.post().uri("/payments/{id}/refund",providerPaymentId)
            .headers(h->{h.setBasicAuth(keyId,keySecret);h.set("X-Refund-Idempotency",refundId.toString());})
            .body(Map.of("amount",amountPaise,"receipt",refundId.toString()))
            .retrieve().body(Map.class);
        if(response==null||!(response.get("id") instanceof String id)||id.isBlank()
            ||!(response.get("amount") instanceof Number value)||value.longValue()!=amountPaise
            ||!providerPaymentId.equals(response.get("payment_id")))throw new IllegalStateException("invalid Razorpay refund response");
        return id;
    }
}
