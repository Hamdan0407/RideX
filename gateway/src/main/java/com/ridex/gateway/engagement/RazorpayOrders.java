package com.ridex.gateway.engagement;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class RazorpayOrders {
    private final String keyId;
    private final String keySecret;
    private final RestClient client=RestClient.builder().baseUrl("https://api.razorpay.com/v1").requestFactory(requestFactory()).build();
    private static org.springframework.http.client.SimpleClientHttpRequestFactory requestFactory(){
        var factory=new org.springframework.http.client.SimpleClientHttpRequestFactory();factory.setConnectTimeout(2000);factory.setReadTimeout(5000);return factory;
    }
    public RazorpayOrders(@Value("${ridex.release6.razorpay-key-id:}") String keyId,
                          @Value("${ridex.release6.razorpay-key-secret:}") String keySecret){this.keyId=keyId;this.keySecret=keySecret;}
    public String create(UUID paymentId,long amountPaise){
        if(keyId.isBlank()||keySecret.isBlank())throw new IllegalStateException("Razorpay test or live credentials are not configured");
        @SuppressWarnings("unchecked") Map<String,Object> found=client.get().uri(uri->uri.path("/orders").queryParam("receipt",paymentId.toString()).build())
            .headers(h->h.setBasicAuth(keyId,keySecret)).retrieve().body(Map.class);
        if(found!=null&&found.get("items") instanceof java.util.List<?> items){
            for(Object item:items)if(item instanceof Map<?,?> order&&paymentId.toString().equals(order.get("receipt"))){
                if(!"INR".equals(order.get("currency"))||!(order.get("amount") instanceof Number amount)||amount.longValue()!=amountPaise)
                    throw new IllegalStateException("existing Razorpay order mismatch");
                if(order.get("id") instanceof String id&&!id.isBlank())return id;
            }
        }
        @SuppressWarnings("unchecked") Map<String,Object> response=client.post().uri("/orders")
            .headers(h->h.setBasicAuth(keyId,keySecret))
            .body(Map.of("amount",amountPaise,"currency","INR","receipt",paymentId.toString()))
            .retrieve().body(Map.class);
        if(response==null||!(response.get("id") instanceof String id)||id.isBlank()
            ||!"INR".equals(response.get("currency"))||!(response.get("amount") instanceof Number value)||value.longValue()!=amountPaise)
            throw new IllegalStateException("invalid Razorpay order response");
        return id;
    }
}
