package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.identity.JwtService;
import com.ridex.gateway.matching.MatchingService;
import com.ridex.gateway.ride.PricingConfiguration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_REDIS",matches="true")
@SpringBootTest
@AutoConfigureMockMvc
class Release5ApiRideFlowTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;
    @Autowired PricingConfiguration prices;
    @Autowired MatchingService matching;
    @Autowired StringRedisTemplate redis;
    private String bearer(UUID subject,String role){return "Bearer "+jwt.issue(subject,role);}
    private String key(){return UUID.randomUUID().toString();}
    @Test void gatewayCommandsAndContractsCompleteOwnedRide()throws Exception{
        redis.delete("ridex:drivers:geo:v1");
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID(),passenger=UUID.randomUUID(),other=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"API Flow Driver","APPROVED",now,now);
        db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",UUID.randomUUID(),driver,"BIKE",key(),"APPROVED",now,now);
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",key(),10000,1200,300,200,500,10000,0,0),passenger,"API flow fixture","api-flow");
        String driverAuth=bearer(user,"DRIVER"),passengerAuth=bearer(passenger,"PASSENGER");
        mvc.perform(post("/api/v1/drivers/me/online").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",0))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ONLINE"));
        mvc.perform(post("/api/v1/drivers/me/location").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",1)
            .contentType("application/json").content("{\"latitude\":99,\"longitude\":80.2707,\"observedAt\":\""+OffsetDateTime.now()+"\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").exists());
        mvc.perform(post("/api/v1/drivers/me/location").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",1)
            .contentType("application/json").content("{\"latitude\":13.0827,\"longitude\":80.2707,\"observedAt\":\""+OffsetDateTime.now()+"\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.driverId").value(driver.toString()));
        String rideBody="{\"category\":\"BIKE\",\"pickup\":{\"latitude\":13.0827,\"longitude\":80.2707},\"destination\":{\"latitude\":13.0674,\"longitude\":80.2376}}";
        String created=mvc.perform(post("/api/v1/rides").header("Authorization",passengerAuth).header("Idempotency-Key",key()).header("X-Correlation-Id","release5-api-flow")
            .contentType("application/json").content(rideBody)).andExpect(status().isCreated())
            .andExpect(header().exists("X-Correlation-Id")).andExpect(jsonPath("$.status").value("REQUESTED"))
            .andReturn().getResponse().getContentAsString();
        UUID ride=UUID.fromString(json.readTree(created).path("id").asText());
        matching.advance(ride);
        JsonNode offers=json.readTree(mvc.perform(get("/api/v1/drivers/me/offers").header("Authorization",driverAuth))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode offer=null;for(JsonNode candidate:offers)if(ride.toString().equals(candidate.path("rideId").asText()))offer=candidate;
        assertThat(offer).isNotNull();String offerId=offer.path("id").asText();long offerVersion=offer.path("version").asLong();
        mvc.perform(get("/api/v1/drivers/me/offers/"+offerId).header("Authorization",bearer(other,"DRIVER"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/drivers/me/offers/"+offerId+"/accept").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",offerVersion+1))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").exists());
        mvc.perform(post("/api/v1/drivers/me/offers/"+offerId+"/accept").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",offerVersion))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRIVER_ASSIGNED"));
        mvc.perform(get("/api/v1/rides/"+ride+"/driver").header("Authorization",passengerAuth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.driverId").value(driver.toString()));
        mvc.perform(get("/api/v1/rides/"+ride+"/tracking").header("Authorization",bearer(other,"PASSENGER")))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").exists());
        long version=db.queryForObject("select version from rides where id=?",Long.class,ride);
        mvc.perform(post("/api/v1/drivers/me/rides/"+ride+"/arrive").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",version))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRIVER_WAITING"));
        version=db.queryForObject("select version from rides where id=?",Long.class,ride);
        mvc.perform(post("/api/v1/drivers/me/rides/"+ride+"/start").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",version))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RIDE_STARTED"));
        version=db.queryForObject("select version from rides where id=?",Long.class,ride);
        mvc.perform(post("/api/v1/drivers/me/rides/"+ride+"/complete").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",version))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RIDE_COMPLETED"));
        mvc.perform(post("/api/v1/drivers/me/rides/"+ride+"/cancel").header("Authorization",driverAuth).header("Idempotency-Key",key()).header("If-Match",version+1)
            .contentType("application/json").content("{\"reason\":\"late\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").exists());
        assertThat(db.queryForObject("select final_total_paise from rides where id=?",Long.class,ride)).isPositive();
        String next=mvc.perform(post("/api/v1/rides").header("Authorization",passengerAuth).header("Idempotency-Key",key())
            .contentType("application/json").content(rideBody)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID nextRide=UUID.fromString(json.readTree(next).path("id").asText());
        matching.advance(nextRide);
        JsonNode nextOffers=json.readTree(mvc.perform(get("/api/v1/drivers/me/offers").header("Authorization",driverAuth))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode nextOffer=null;for(JsonNode candidate:nextOffers)if(nextRide.toString().equals(candidate.path("rideId").asText()))nextOffer=candidate;
        assertThat(nextOffer).isNotNull();
        mvc.perform(post("/api/v1/drivers/me/offers/"+nextOffer.path("id").asText()+"/reject").header("Authorization",driverAuth)
            .header("Idempotency-Key",key()).header("If-Match",nextOffer.path("version").asLong()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
    }
}
