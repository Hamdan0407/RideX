package com.ridex.gateway;

import com.ridex.gateway.identity.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties="ridex.onboarding.outbox-poll-ms=3600000")
@AutoConfigureMockMvc
class OnboardingSecurityTests {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    private String bearer(String role) { return "Bearer "+jwt.issue(UUID.randomUUID(),role); }
    @Test void supportCanReadButCannotReview() throws Exception {
        UUID id=UUID.randomUUID();
        mvc.perform(get("/api/v1/support/drivers/"+id).header("Authorization",bearer("SUPPORT_AGENT"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/admin/documents/"+id+"/approve").header("Authorization",bearer("SUPPORT_AGENT"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/vehicles/"+id+"/approve").header("Authorization",bearer("SUPPORT_AGENT"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/documents/"+id+"/reject").header("Authorization",bearer("SUPPORT_AGENT")).contentType("application/json").content("{\"reason\":\"test\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/vehicles/"+id+"/reject").header("Authorization",bearer("SUPPORT_AGENT")).contentType("application/json").content("{\"reason\":\"test\"}")).andExpect(status().isForbidden());
    }
    @Test void passengerAndMissingTokenCannotReadSupportOrAdmin() throws Exception {
        UUID id=UUID.randomUUID();
        mvc.perform(get("/api/v1/support/drivers/"+id).header("Authorization",bearer("PASSENGER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/drivers/"+id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/drivers/"+id).header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/admin/vehicles/"+id+"/approve").header("Authorization",bearer("DRIVER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/drivers/"+id).header("Authorization",bearer("ADMIN"))).andExpect(status().isNotFound());
    }
    @Test void weakOrMissingJwtSecretFailsClosed() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->new JwtService("",900));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->new JwtService("too-short",900));
    }
    @Test void expiredTokenAndInvalidRoleClaimFailClosed() throws Exception {
        String expired=new JwtService("test-only-key-0123456789-0123456789-0123456789",-1).issue(UUID.randomUUID(),"ADMIN");
        mvc.perform(get("/api/v1/admin/drivers").header("Authorization","Bearer "+expired)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/drivers").header("Authorization",bearer("ROOT"))).andExpect(status().isUnauthorized());
    }
    @Test void forbiddenResponsePreservesCorrelationAndErrorContract() throws Exception {
        mvc.perform(get("/api/v1/admin/drivers").header("Authorization",bearer("SUPPORT_AGENT")).header("X-Correlation-Id","contract-correlation"))
           .andExpect(status().isForbidden())
           .andExpect(header().string("X-Correlation-Id","contract-correlation"))
           .andExpect(jsonPath("$.code").value("FORBIDDEN"))
           .andExpect(jsonPath("$.correlationId").value("contract-correlation"));
    }
    @Test void everyAdminOnboardingRouteRejectsSupportAndPassengerMutations() throws Exception {
        UUID id=UUID.randomUUID();
        for(String path:new String[]{"/api/v1/admin/documents/"+id+"/approve","/api/v1/admin/documents/"+id+"/reject",
                "/api/v1/admin/vehicles/"+id+"/approve","/api/v1/admin/vehicles/"+id+"/reject",
                "/api/v1/admin/drivers/"+id+"/approve","/api/v1/admin/drivers/"+id+"/reject"}) {
            mvc.perform(post(path).header("Authorization",bearer("SUPPORT_AGENT")).contentType("application/json").content("{\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
            mvc.perform(post(path).header("Authorization",bearer("PASSENGER")).contentType("application/json").content("{\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
        }
        for(String path:new String[]{"/api/v1/admin/drivers","/api/v1/admin/drivers/"+id,"/api/v1/admin/drivers/"+id+"/documents",
                "/api/v1/admin/documents/"+id,"/api/v1/admin/vehicles","/api/v1/admin/vehicles/"+id}) {
            mvc.perform(get(path).header("Authorization",bearer("PASSENGER"))).andExpect(status().isForbidden());
            mvc.perform(get(path).header("Authorization",bearer("SUPPORT_AGENT"))).andExpect(status().isForbidden());
        }
    }
}
