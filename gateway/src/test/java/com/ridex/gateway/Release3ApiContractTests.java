package com.ridex.gateway;

import com.ridex.gateway.identity.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Release3ApiContractTests {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired org.springframework.jdbc.core.JdbcTemplate db;
    @Autowired com.ridex.gateway.driver.OnboardingOutboxService outbox;
    private String token(String role){return "Bearer "+jwt.issue(UUID.randomUUID(),role);}

    @Test void routeAuthenticationRoleAndPaginationMatrix() throws Exception {
        UUID id=UUID.randomUUID();
        for(String path:new String[]{"/api/v1/drivers/me","/api/v1/drivers/me/status","/api/v1/drivers/me/documents",
                "/api/v1/drivers/me/vehicles","/api/v1/drivers/me/vehicles/"+id,
                "/api/v1/admin/drivers","/api/v1/admin/drivers/"+id,"/api/v1/admin/drivers/"+id+"/documents",
                "/api/v1/admin/documents/"+id,"/api/v1/admin/vehicles","/api/v1/admin/vehicles/"+id,
                "/api/v1/support/drivers/"+id,"/api/v1/support/drivers/"+id+"/documents",
                "/api/v1/support/drivers/"+id+"/timeline"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
        for(String path:new String[]{"/api/v1/admin/drivers","/api/v1/admin/vehicles"}) {
            mvc.perform(get(path).header("Authorization",token("ADMIN"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray()).andExpect(jsonPath("$.page.page").value(0))
                .andExpect(jsonPath("$.page.size").value(20)).andExpect(jsonPath("$.page.totalElements").isNumber());
            mvc.perform(get(path).header("Authorization",token("SUPPORT_AGENT"))).andExpect(status().isForbidden());
            mvc.perform(get(path+"?sort=createdAt,drop%20table%20drivers").header("Authorization",token("ADMIN")))
                .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v1/admin/drivers?page=-1").header("Authorization",token("ADMIN")))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").exists());
        mvc.perform(get("/api/v1/admin/drivers?size=101").header("Authorization",token("ADMIN")))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").exists());
        mvc.perform(get("/api/v1/admin/drivers?status=UNKNOWN").header("Authorization",token("ADMIN")))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/vehicles?status=UNKNOWN").header("Authorization",token("ADMIN")))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/support/drivers/"+id+"/timeline").header("Authorization",token("SUPPORT_AGENT")))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/support/drivers/"+id+"/timeline").header("Authorization",token("PASSENGER")))
            .andExpect(status().isForbidden());
    }

    @Test void requestValidationAndErrorEnvelopeForOnboarding() throws Exception {
        String passenger=token("PASSENGER");
        mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",passenger).header("X-Correlation-Id","api-contract")
            .contentType("application/json").content("{\"legalName\":\"\"}"))
            .andExpect(status().isBadRequest()).andExpect(header().string("X-Correlation-Id","api-contract"))
            .andExpect(jsonPath("$.correlationId").value("api-contract"));
        mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",passenger)
            .contentType("application/json").content("{\"legalName\":\"API Contract Driver\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.id").exists()).andExpect(jsonPath("$.userId").exists());
        mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",passenger).contentType("application/json")
            .content("{\"documentType\":\"DRIVING_LICENSE\",\"storageKey\":\"private/test\",\"mimeType\":\"text/plain\",\"fileSize\":1,\"expiryDate\":\"2099-01-01\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").exists());
        mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",passenger).contentType("application/json")
            .content("{\"documentType\":\"DRIVING_LICENSE\",\"storageKey\":\"private/test\",\"mimeType\":\"application/pdf\",\"fileSize\":0,\"expiryDate\":\"2099-01-01\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").exists());
    }
    @Test void validationResponseDoesNotEchoSensitiveInput() throws Exception {
        String marker="PRIVATE_DRIVER_DOCUMENT_MARKER_"+"x".repeat(170);
        String body=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",token("PASSENGER"))
            .contentType("application/json").content("{\"legalName\":\""+marker+"\"}"))
            .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(body).doesNotContain(marker).contains("VALIDATION_ERROR");
    }
    @Test void idempotencyKeyIsRequiredPersistedAndBoundToRequest() throws Exception {
        String passenger=token("PASSENGER"),key=UUID.randomUUID().toString();
        mvc.perform(post("/api/v1/drivers/applications").header("Authorization",passenger)
            .contentType("application/json").content("{\"legalName\":\"Idempotency Example\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        String first=mvc.perform(post("/api/v1/drivers/applications").header("Authorization",passenger)
            .header("Idempotency-Key",key).contentType("application/json").content("{\"legalName\":\"Idempotency Example\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String replay=mvc.perform(post("/api/v1/drivers/applications").header("Authorization",passenger)
            .header("Idempotency-Key",key).contentType("application/json").content("{\"legalName\":\"Idempotency Example\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(replay).isEqualTo(first);
        UUID driver=UUID.fromString(new com.fasterxml.jackson.databind.ObjectMapper().readTree(first).path("id").asText());
        org.assertj.core.api.Assertions.assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=? and event_type='DriverRegistered'",Integer.class,driver)).isEqualTo(1);
        mvc.perform(post("/api/v1/drivers/applications").header("Authorization",passenger)
            .header("Idempotency-Key",key).contentType("application/json").content("{\"legalName\":\"Different\"}"))
            .andExpect(status().isConflict());
    }
    @Test void adminReviewRequiresClientVersionAndRejectsStaleVersion() throws Exception {
        UUID driver=UUID.randomUUID(),subject=UUID.randomUUID(),document=UUID.randomUUID();
        var now=java.time.OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,subject,"Version Review","UNDER_REVIEW",now,now);
        db.update("insert into driver_documents(id,driver_id,document_type,storage_key,mime_type,file_size,expiry_date,status,submitted_at) values(?,?,?,?,?,?,?,?,?)",document,driver,"DRIVING_LICENSE","private/version","application/pdf",100,java.time.LocalDate.now().plusDays(3),"SUBMITTED",now);
        String admin=token("ADMIN"),path="/api/v1/admin/documents/"+document+"/approve";
        mvc.perform(post(path).header("Authorization",admin).header("Idempotency-Key",UUID.randomUUID().toString()))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post(path).header("Authorization",admin).header("Idempotency-Key",UUID.randomUUID().toString()).header("If-Match","7"))
            .andExpect(status().isConflict());
        mvc.perform(post(path).header("Authorization",admin).header("Idempotency-Key",UUID.randomUUID().toString()).header("If-Match","0"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        org.assertj.core.api.Assertions.assertThat(db.queryForObject("select count(*) from onboarding_audit_events where document_id=? and action='DOCUMENT_APPROVED'",Integer.class,document)).isEqualTo(1);
    }
    @Test void adminReadRateLimitReturnsStandard429Envelope() throws Exception {
        String admin=token("ADMIN");
        for(int i=0;i<60;i++)mvc.perform(get("/api/v1/admin/vehicles").header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/vehicles").header("Authorization",admin).header("X-Correlation-Id","rate-check"))
            .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMITED"))
            .andExpect(jsonPath("$.correlationId").value("rate-check"));
    }
    @Test void documentDeletionIsOwnedAuditedIdempotentAndRecalculates() throws Exception {
        UUID subject=UUID.randomUUID();String owner="Bearer "+jwt.issue(subject,"DRIVER");
        String other=token("DRIVER");
        String created=mvc.perform(post("/api/v1/drivers/applications").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content("{\"legalName\":\"Delete Test\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        UUID driver=UUID.fromString(new com.fasterxml.jackson.databind.ObjectMapper().readTree(created).path("id").asText());
        mvc.perform(post("/api/v1/drivers/me/documents").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content("{\"documentType\":\"GOVERNMENT_ID\",\"storageKey\":\"private/delete-test\",\"mimeType\":\"application/pdf\",\"fileSize\":100}"))
            .andExpect(status().isOk());
        UUID document=db.queryForObject("select id from driver_documents where driver_id=?",UUID.class,driver);
        String path="/api/v1/drivers/me/documents/"+document,key=UUID.randomUUID().toString();
        mvc.perform(delete(path).header("Authorization",other).header("Idempotency-Key",UUID.randomUUID().toString()))
            .andExpect(status().isNotFound());
        mvc.perform(delete(path).header("Authorization",owner).header("Idempotency-Key",key)).andExpect(status().isOk());
        mvc.perform(delete(path).header("Authorization",owner).header("Idempotency-Key",key)).andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(db.queryForObject("select count(*) from driver_documents where id=?",Integer.class,document)).isZero();
        org.assertj.core.api.Assertions.assertThat(db.queryForObject("select count(*) from onboarding_audit_events where document_id=? and action='DOCUMENT_DELETED'",Integer.class,document)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=? and event_type='DriverDocumentDeleted'",Integer.class,driver)).isEqualTo(1);
    }
    @Test void everyRelease3MutationRouteEnforcesAuthenticationAndRole() throws Exception {
        String id=UUID.randomUUID().toString();
        String[] driverPosts={"/api/v1/drivers/applications","/api/v1/drivers/me/documents",
            "/api/v1/drivers/me/vehicles","/api/v1/drivers/me/vehicles/"+id+"/documents"};
        String[] adminPosts={"/api/v1/admin/documents/"+id+"/approve","/api/v1/admin/documents/"+id+"/reject",
            "/api/v1/admin/vehicles/"+id+"/approve","/api/v1/admin/vehicles/"+id+"/reject",
            "/api/v1/admin/drivers/"+id+"/approve","/api/v1/admin/drivers/"+id+"/reject",
            "/api/v1/admin/onboarding/outbox/"+id+"/replay"};
        for(String path:driverPosts){
            mvc.perform(post(path).header("Idempotency-Key",UUID.randomUUID().toString()).contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
            mvc.perform(post(path).header("Authorization",token("SUPPORT_AGENT")).header("Idempotency-Key",UUID.randomUUID().toString())
                .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        }
        for(String path:adminPosts){
            mvc.perform(post(path).header("Idempotency-Key",UUID.randomUUID().toString()).header("If-Match","0")
                .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
            mvc.perform(post(path).header("Authorization",token("SUPPORT_AGENT")).header("Idempotency-Key",UUID.randomUUID().toString())
                .header("If-Match","0").contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        }
        for(var builder:new org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder[]{
            put("/api/v1/drivers/me"),put("/api/v1/drivers/me/vehicles/"+id),delete("/api/v1/drivers/me/documents/"+id)}) {
            mvc.perform(builder.header("Idempotency-Key",UUID.randomUUID().toString()).contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        }
    }
    @Test void everyRelease3ReadRouteEnforcesItsRoleBoundary() throws Exception {
        String id=UUID.randomUUID().toString();
        for(String path:new String[]{"/api/v1/drivers/me","/api/v1/drivers/me/status",
                "/api/v1/drivers/me/documents","/api/v1/drivers/me/vehicles","/api/v1/drivers/me/vehicles/"+id})
            mvc.perform(get(path).header("Authorization",token("SUPPORT_AGENT"))).andExpect(status().isForbidden());
        for(String path:new String[]{"/api/v1/admin/drivers","/api/v1/admin/drivers/"+id,
                "/api/v1/admin/drivers/"+id+"/documents","/api/v1/admin/documents/"+id,
                "/api/v1/admin/vehicles","/api/v1/admin/vehicles/"+id})
            mvc.perform(get(path).header("Authorization",token("PASSENGER"))).andExpect(status().isForbidden());
        for(String path:new String[]{"/api/v1/support/drivers/"+id,
                "/api/v1/support/drivers/"+id+"/documents","/api/v1/support/drivers/"+id+"/timeline"})
            mvc.perform(get(path).header("Authorization",token("DRIVER"))).andExpect(status().isForbidden());
    }
    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void sensitiveDocumentValuesStayOutOfLogsAndResponses(org.springframework.boot.test.system.CapturedOutput output) throws Exception {
        String owner=token("DRIVER"),marker="PRIVATE_DOCUMENT_STORAGE_MARKER_"+UUID.randomUUID();
        mvc.perform(post("/api/v1/drivers/applications").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content("{\"legalName\":\"Log Safety\"}"))
            .andExpect(status().isOk());
        String response=mvc.perform(post("/api/v1/drivers/me/documents").header("Authorization",owner)
            .header("Idempotency-Key",UUID.randomUUID().toString()).contentType("application/json")
            .content("{\"documentType\":\"GOVERNMENT_ID\",\"storageKey\":\""+marker+"\",\"mimeType\":\"text/plain\",\"fileSize\":100}"))
            .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(response).doesNotContain(marker);
        org.assertj.core.api.Assertions.assertThat(output.getAll()).doesNotContain(marker);
    }
    @Test void vehicleCategoryAndDuplicateRegistrationUseContractErrors() throws Exception {
        String owner=token("DRIVER");
        mvc.perform(post("/api/v1/drivers/applications").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content("{\"legalName\":\"Vehicle Validation\"}"))
            .andExpect(status().isOk());
        String registration="TN-"+UUID.randomUUID();
        String invalid="{\"category\":\"LIMO\",\"registrationNumber\":\""+registration+"\"}";
        mvc.perform(post("/api/v1/drivers/me/vehicles").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content(invalid))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        String valid="{\"category\":\"BIKE\",\"registrationNumber\":\""+registration+"\"}";
        mvc.perform(post("/api/v1/drivers/me/vehicles").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content(valid))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/drivers/me/vehicles").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .contentType("application/json").content(valid))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFLICT"));
    }
    @Test void adminCanReplayOnlyFailedOutboxEventsWithAuditAndIdempotency() throws Exception {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","replay-api","{}");
        db.update("update onboarding_outbox set status='FAILED',retry_count=5 where event_id=?",event);
        String admin=token("ADMIN"),path="/api/v1/admin/onboarding/outbox/"+event+"/replay",key=UUID.randomUUID().toString();
        mvc.perform(post(path).header("Authorization",admin).header("Idempotency-Key",key))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        mvc.perform(post(path).header("Authorization",admin).header("Idempotency-Key",key))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        org.assertj.core.api.Assertions.assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
        org.assertj.core.api.Assertions.assertThat(db.queryForObject("select count(*) from onboarding_audit_events where action='OUTBOX_REPLAY_REQUESTED' and reason=?",Integer.class,event.toString())).isEqualTo(1);
    }
}
