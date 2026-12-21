package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.ridex.gateway.identity.JwtService;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class Release5ApiSecurityTests {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate db;
    @Autowired PricingConfiguration pricing;
    @Autowired RideService rides;
    @Test void assignedDriverAndTrackingAreOwnedAndOffersAreDriverOnly()throws Exception{
        UUID passenger=UUID.randomUUID(),other=UUID.randomUUID(),driverUser=UUID.randomUUID(),driver=UUID.randomUUID(),vehicle=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,driverUser,"Assigned Driver","APPROVED",now,now);
        db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",vehicle,driver,"BIKE",UUID.randomUUID().toString(),"APPROVED",now,now);
        db.update("insert into driver_availability(driver_id,state,latitude,longitude,location_at,last_seen_at,updated_at) values(?,?,?,?,?,?,?)",driver,"BUSY",13.0827,80.2707,now,now,now);
        pricing.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"api fixture","api-test");
        var ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"api-test");
        String path="/api/v1/rides/"+ride.id();
        String owner="Bearer "+jwt.issue(passenger,"PASSENGER"),otherToken="Bearer "+jwt.issue(other,"PASSENGER"),driverToken="Bearer "+jwt.issue(driverUser,"DRIVER");
        mvc.perform(get(path+"/driver").header("Authorization",owner)).andExpect(status().isNotFound());
        db.update("update rides set status='DRIVER_ASSIGNED',driver_id=?,version=version+1 where id=?",driver,ride.id());
        mvc.perform(get(path+"/driver").header("Authorization",owner)).andExpect(status().isOk()).andExpect(jsonPath("$.driverId").value(driver.toString()));
        mvc.perform(get(path+"/tracking").header("Authorization",owner)).andExpect(status().isOk()).andExpect(jsonPath("$.latitude").value(13.0827));
        mvc.perform(get(path+"/driver").header("Authorization",otherToken)).andExpect(status().isNotFound());
        mvc.perform(get(path+"/tracking").header("Authorization",otherToken)).andExpect(status().isNotFound());
        mvc.perform(get(path+"/tracking")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/drivers/me/offers").header("Authorization",owner)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/drivers/me/offers").header("Authorization",driverToken)).andExpect(status().isOk());
        assertThat(db.queryForObject("select count(*) from ride_outbox where aggregate_id=?",Integer.class,ride.id())).isEqualTo(1);
    }
    @Test void onlineCommandEnforcesRoleVersionAndPersistedIdempotency()throws Exception{
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID(),passenger=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Presence Fixture","APPROVED",now,now);
        String path="/api/v1/drivers/me/online",key=UUID.randomUUID().toString(),token="Bearer "+jwt.issue(user,"DRIVER");
        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).header("Authorization","Bearer "+jwt.issue(passenger,"PASSENGER")).header("Idempotency-Key",key).header("If-Match","0")).andExpect(status().isForbidden());
        mvc.perform(post(path).header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"ADMIN")).header("Idempotency-Key",key).header("If-Match","0")).andExpect(status().isForbidden());
        mvc.perform(post(path).header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"SUPPORT_AGENT")).header("Idempotency-Key",key).header("If-Match","0")).andExpect(status().isForbidden());
        String first=mvc.perform(post(path).header("Authorization",token).header("Idempotency-Key",key).header("If-Match","0"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ONLINE")).andReturn().getResponse().getContentAsString();
        String replay=mvc.perform(post(path).header("Authorization",token).header("Idempotency-Key",key).header("If-Match","0"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(first);
        assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=? and event_type='DriverOnline'",Integer.class,driver)).isEqualTo(1);
        mvc.perform(post(path).header("Authorization",token).header("Idempotency-Key",UUID.randomUUID().toString()).header("If-Match","0"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/drivers/me/offline").header("Authorization",token).header("Idempotency-Key",UUID.randomUUID().toString()).header("If-Match","0"))
            .andExpect(status().isConflict());
    }
    @Test void healthIsPublicAndMetricsRequireAuthentication()throws Exception{
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics").header("Authorization","Bearer "+jwt.issue(UUID.randomUUID(),"ADMIN"))).andExpect(status().isOk());
    }
}
