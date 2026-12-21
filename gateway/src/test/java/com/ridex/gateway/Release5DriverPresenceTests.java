package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ridex.gateway.matching.DriverPresenceService;
import com.ridex.gateway.identity.JwtService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Release5DriverPresenceTests {
    @Autowired JdbcTemplate db;
    @Autowired DriverPresenceService presence;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    UUID user;
    UUID driver;
    @BeforeEach void driverFixture(){
        user=UUID.randomUUID();driver=UUID.randomUUID();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Fixture Driver","UNDER_REVIEW",OffsetDateTime.now(),OffsetDateTime.now());
    }
    @Test void onlyApprovedDriverMayGoOnline(){
        assertThatThrownBy(()->presence.online(user,"test-correlation")).isInstanceOf(IllegalStateException.class);
        db.update("update drivers set status='APPROVED' where id=?",driver);
        assertThat(presence.online(user,"test-correlation").state()).isEqualTo("ONLINE");
        assertThat(db.queryForObject("select count(*) from driver_availability_audit where driver_id=?",Integer.class,driver)).isEqualTo(1);
    }
    @Test void rejectsInvalidAndReplayedPositions(){
        db.update("update drivers set status='APPROVED' where id=?",driver);
        presence.online(user,"test-correlation");
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        assertThatThrownBy(()->presence.location(user,new DriverPresenceService.Position(91,80,now),"test-correlation")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->presence.location(user,new DriverPresenceService.Position(12,80,now.minusMinutes(2)),"test-correlation")).isInstanceOf(IllegalArgumentException.class);
        assertThat(presence.location(user,new DriverPresenceService.Position(13.0827,80.2707,now),"test-correlation").locationAt().toInstant()).isCloseTo(now.toInstant(),org.assertj.core.api.Assertions.within(1,java.time.temporal.ChronoUnit.MICROS));
        assertThatThrownBy(()->presence.location(user,new DriverPresenceService.Position(13.0828,80.2708,now),"test-correlation")).isInstanceOf(IllegalArgumentException.class);
        presence.offline(user,"test-correlation");
        assertThatThrownBy(()->presence.location(user,new DriverPresenceService.Position(13.0828,80.2708,now.plusSeconds(2)),"test-correlation")).isInstanceOf(IllegalStateException.class);
    }
    @Test void locationAndOffersRequireDriverRoleAndOwnIdentity()throws Exception{
        String driverToken="Bearer "+jwt.issue(user,"DRIVER");
        String passengerToken="Bearer "+jwt.issue(UUID.randomUUID(),"PASSENGER");
        mvc.perform(post("/api/v1/drivers/me/online")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/drivers/me/online").header("Authorization",passengerToken)).andExpect(status().isForbidden());
        db.update("update drivers set status='APPROVED' where id=?",driver);
        UUID key=UUID.randomUUID();
        String first=mvc.perform(post("/api/v1/drivers/me/online").header("Authorization",driverToken).header("Idempotency-Key",key).header("If-Match",0)).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ONLINE")).andReturn().getResponse().getContentAsString();
        String replay=mvc.perform(post("/api/v1/drivers/me/online").header("Authorization",driverToken).header("Idempotency-Key",key).header("If-Match",0)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(first);
        mvc.perform(post("/api/v1/drivers/me/location").header("Authorization",driverToken).header("Idempotency-Key",UUID.randomUUID()).header("If-Match",0).contentType("application/json").content("{\"latitude\":13.0827,\"longitude\":80.2707,\"observedAt\":\""+OffsetDateTime.now(ZoneOffset.UTC)+"\"}"))
            .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/drivers/me/location").header("Authorization",passengerToken).contentType("application/json").content("{\"latitude\":13.0827,\"longitude\":80.2707,\"observedAt\":\"2026-12-20T12:00:00Z\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/drivers/me/offers/"+UUID.randomUUID()).header("Authorization",driverToken)).andExpect(status().isNotFound());
    }
}
