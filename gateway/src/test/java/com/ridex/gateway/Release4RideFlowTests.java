package com.ridex.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.identity.JwtService;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Release4RideFlowTests {
    @Autowired MockMvc mvc;@Autowired JwtService jwt;@Autowired JdbcTemplate db;@Autowired ObjectMapper json;
    @Autowired com.ridex.gateway.ride.PricingConfiguration configuration;
    UUID passenger;
    String token;
    static final String ROUTE="{\"category\":\"BIKE\",\"pickup\":{\"latitude\":13.0827,\"longitude\":80.2707},\"destination\":{\"latitude\":13.0674,\"longitude\":80.2376}}";
    @BeforeEach void config(){
        passenger=UUID.randomUUID();token="Bearer "+jwt.issue(passenger,"PASSENGER");
        configuration.createAndActivate(new com.ridex.gateway.ride.PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),
            10000,1200,300,200,500,10000,0,0),passenger,"test fixture","release4-test");
    }
    @Test void estimateIsServerCalculatedAndRideCreationIsAtomicAndIdempotent()throws Exception{
        String quote=mvc.perform(post("/api/v1/rides/estimate").header("Authorization",token).contentType("application/json").content(ROUTE))
            .andExpect(status().isOk()).andExpect(jsonPath("$.currency").value("INR")).andExpect(jsonPath("$.fare.totalEstimatedFare").isNumber()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(quote).path("fare").path("totalEstimatedFare").asLong()).isGreaterThan(10000);
        UUID estimateId=UUID.fromString(json.readTree(quote).path("estimateId").asText());
        assertThat(db.queryForObject("select pricing_version from fare_estimates where id=?",String.class,estimateId))
            .isEqualTo(json.readTree(quote).path("pricingVersion").asText());
        String key=UUID.randomUUID().toString();
        String first=mvc.perform(post("/api/v1/rides").header("Authorization",token).header("Idempotency-Key",key).header("X-Correlation-Id","ride-flow-1")
            .contentType("application/json").content(ROUTE)).andExpect(status().isCreated()).andExpect(header().string("X-Correlation-Id","ride-flow-1"))
            .andExpect(jsonPath("$.status").value("REQUESTED")).andReturn().getResponse().getContentAsString();
        String replay=mvc.perform(post("/api/v1/rides").header("Authorization",token).header("Idempotency-Key",key)
            .contentType("application/json").content(ROUTE)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(first);
        UUID id=UUID.fromString(json.readTree(first).path("id").asText());
        assertThat(db.queryForObject("select count(*) from ride_outbox where aggregate_id=?",Integer.class,id)).isEqualTo(1);
        mvc.perform(get("/api/v1/rides/"+id).header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"PASSENGER"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/rides/"+id).header("Authorization",token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/rides/"+id+"/timeline").header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].action").value("RIDE_REQUESTED"));
        mvc.perform(get("/api/v1/rides/"+id+"/timeline").header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"PASSENGER")))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/rides/"+id).header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/rides/"+id).header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"SUPPORT_AGENT"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/rides").header("Authorization",token)).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id.toString()));
    }
    @Test void cancellationEnforcesVersionAndPermissions()throws Exception{
        String created=mvc.perform(post("/api/v1/rides").header("Authorization",token).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content(ROUTE)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id=UUID.fromString(json.readTree(created).path("id").asText());
        mvc.perform(post("/api/v1/rides/"+id+"/cancel").header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"PASSENGER"))
            .header("Idempotency-Key",UUID.randomUUID().toString()).contentType("application/json").content("{\"reason\":\"Changed plans\",\"expectedVersion\":0}"))
            .andExpect(status().isNotFound());
        String cancelKey=UUID.randomUUID().toString();
        String body=mvc.perform(post("/api/v1/rides/"+id+"/cancel").header("Authorization",token).header("Idempotency-Key",cancelKey)
            .contentType("application/json").content("{\"reason\":\"Changed plans\",\"expectedVersion\":0}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED_BY_PASSENGER")).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).path("cancellationFee").asLong()).isZero();
        String replay=mvc.perform(post("/api/v1/rides/"+id+"/cancel").header("Authorization",token).header("Idempotency-Key",cancelKey)
            .contentType("application/json").content("{\"reason\":\"Changed plans\",\"expectedVersion\":0}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(body);
        assertThat(db.queryForObject("select count(*) from ride_outbox where aggregate_id=?",Integer.class,id)).isEqualTo(2);
        mvc.perform(post("/api/v1/rides/"+id+"/cancel").header("Authorization",token).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content("{\"reason\":\"Again\",\"expectedVersion\":0}"))
            .andExpect(status().isConflict());
    }
    @Test void roleAndValidationMatrix()throws Exception{
        mvc.perform(post("/api/v1/rides").contentType("application/json").content(ROUTE)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/rides").header("Authorization","Bearer invalid.jwt.token")).andExpect(status().isUnauthorized());
        for(String role:new String[]{"ADMIN","DRIVER","SUPPORT_AGENT"})
            mvc.perform(post("/api/v1/rides").header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),role))
                .header("Idempotency-Key",UUID.randomUUID().toString()).contentType("application/json").content(ROUTE)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/rides/estimate").header("Authorization",token).contentType("application/json")
            .content("{\"category\":\"BIKE\",\"pickup\":null,\"destination\":null}"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/rides?size=101").header("Authorization",token)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/rides?sort=drop%20table%20rides").header("Authorization",token)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/rides").header("Authorization",token).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content(ROUTE.replace("\"category\"","\"estimatedFare\":1,\"category\"")))
            .andExpect(status().isBadRequest());
    }
    @Test void estimateRateLimitReturnsStandard429()throws Exception{
        db.update("insert into ride_api_rate_limits(subject_id,operation,window_start,request_count) values(?,?,?,?)",
            passenger,"estimate",java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MINUTES),30);
        token="Bearer "+jwt.issue(passenger,"PASSENGER");
        mvc.perform(post("/api/v1/rides/estimate").header("Authorization",token).header("X-Correlation-Id","rate-limit-test")
            .contentType("application/json").content(ROUTE)).andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.code").value("RATE_LIMITED")).andExpect(jsonPath("$.correlationId").value("rate-limit-test"));
    }
}
