package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.identity.JwtService;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class Release6ApiSecurityTests {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired PricingConfiguration prices;
    @Autowired RideService rides;
    UUID passenger,driverUser,rideId;
    String passengerToken,driverToken,adminToken,supportToken;
    @BeforeEach void setup(){
        passenger=UUID.randomUUID();driverUser=UUID.randomUUID();UUID driver=UUID.randomUUID();
        passengerToken="Bearer "+jwt.issue(passenger,"PASSENGER");driverToken="Bearer "+jwt.issue(driverUser,"DRIVER");
        adminToken="Bearer "+jwt.issue(UUID.randomUUID(),"ADMIN");supportToken="Bearer "+jwt.issue(UUID.randomUUID(),"SUPPORT_AGENT");
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,driverUser,"API Driver","APPROVED",now,now);
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"api fixture","release6-api");
        var ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"release6-api");rideId=ride.id();
        db.update("update rides set status='RIDE_COMPLETED',driver_id=?,final_total_paise=20000 where id=?",driver,rideId);
        db.update("merge into finance_commission_rules(category,basis_points,updated_at) key(category) values('BIKE',2000,?)",now);
    }
    @Test void paymentRoleValidationIdorIdempotencyAndCorrelation()throws Exception{
        String body="{\"rideId\":\""+rideId+"\",\"method\":\"CASH\"}";
        mvc.perform(post("/api/v1/payments").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/payments").header("Authorization",driverToken).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/payments").header("Authorization",passengerToken).header("Idempotency-Key","release6-api-1").contentType("application/json").content("{\"rideId\":null,\"method\":\"CASH\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        var first=mvc.perform(post("/api/v1/payments").header("Authorization",passengerToken).header("Idempotency-Key","release6-api-1").header("X-Correlation-Id","release6-correlation").contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(header().string("X-Correlation-Id","release6-correlation")).andExpect(jsonPath("$.currency").value("INR")).andReturn().getResponse().getContentAsString();
        String id=json.readTree(first).path("id").asText();
        var second=mvc.perform(post("/api/v1/payments").header("Authorization",passengerToken).header("Idempotency-Key","release6-api-1").contentType("application/json").content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).path("id").asText()).isEqualTo(id);
        mvc.perform(get("/api/v1/payments/"+id).header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"PASSENGER"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/payments/"+id+"/cash-collected").header("Authorization",passengerToken).header("Idempotency-Key","release6-cash-1").header("If-Match","0"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/payments/"+id+"/cash-collected").header("Authorization",driverToken).header("Idempotency-Key","release6-cash-1").header("If-Match","0"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CAPTURED"));
        mvc.perform(post("/api/v1/payments/"+id+"/refunds").header("Authorization",passengerToken).header("Idempotency-Key","release6-refund-1").contentType("application/json").content("{\"amountPaise\":100,\"reason\":\"adjustment\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/payments/"+id+"/refunds").header("Authorization",supportToken).header("Idempotency-Key","release6-refund-1").contentType("application/json").content("{\"amountPaise\":100,\"reason\":\"adjustment\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        mvc.perform(post("/api/v1/payments/"+id+"/payouts/settle").header("Authorization",supportToken).header("Idempotency-Key","release6-payout-1").contentType("application/json").content("{\"reference\":\"payout-test-123\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/payments/"+id+"/payouts/settle").header("Authorization",adminToken).header("Idempotency-Key","release6-payout-2").contentType("application/json").content("{\"reference\":\"payout-test-123\"}"))
            .andExpect(status().isConflict());
    }
    @Test void ratingAndNotificationRoleBoundaries()throws Exception{
        String body="{\"score\":5,\"comment\":\"good\"}";
        mvc.perform(post("/api/v1/rides/"+rideId+"/ratings").header("Authorization",supportToken).header("Idempotency-Key","release6-rating-1").contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/rides/"+rideId+"/ratings").header("Authorization",passengerToken).header("Idempotency-Key","release6-rating-1").contentType("application/json").content(body)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/rides/"+rideId+"/ratings").header("Authorization",driverToken).header("Idempotency-Key","release6-rating-2").contentType("application/json").content(body)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/rides/"+rideId+"/ratings").header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"DRIVER")).header("Idempotency-Key","release6-rating-3").contentType("application/json").content(body)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/notifications").header("Authorization",passengerToken)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/finance/commissions/MINI").header("Authorization",passengerToken).header("Idempotency-Key","release6-commission-1").header("If-Match","0").contentType("application/json").content("{\"basisPoints\":2000,\"reason\":\"fixture\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/finance/commissions/MINI").header("Authorization",adminToken).header("Idempotency-Key","release6-commission-1").header("If-Match","0").contentType("application/json").content("{\"basisPoints\":2000,\"reason\":\"fixture\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
    }
    @Test void notificationReadsAreRateLimitedForTheAuthenticatedRecipient()throws Exception{
        for(int i=0;i<60;i++)mvc.perform(get("/api/v1/notifications").header("Authorization",passengerToken)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/notifications").header("Authorization",passengerToken))
            .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }
}
