package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.identity.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class Release7OperationsTests {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    UUID passenger1, passenger2, supportAgent, adminUser;
    String passenger1Token, passenger2Token, supportToken, adminToken;

    @BeforeEach
    void setup() {
        passenger1 = UUID.randomUUID();
        passenger2 = UUID.randomUUID();
        supportAgent = UUID.randomUUID();
        adminUser = UUID.randomUUID();

        passenger1Token = jwt.issue(passenger1, "PASSENGER");
        passenger2Token = jwt.issue(passenger2, "PASSENGER");
        supportToken = jwt.issue(supportAgent, "SUPPORT_AGENT");
        adminToken = jwt.issue(adminUser, "ADMIN");
    }

    @Test
    void supportCaseLifecycleAndRbacEnforced() throws Exception {
        String idemKey = "idem-" + UUID.randomUUID();
        String createBody = """
            {
              "category": "PAYMENT_ISSUE",
              "subject": "Double charge on ride",
              "description": "Charged twice for the same trip",
              "priority": "HIGH"
            }
            """;

        String createdJson = mvc.perform(post("/api/v1/support/cases")
                .header("Authorization", "Bearer " + passenger1Token)
                .header("Idempotency-Key", idemKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("OPEN"))
            .andExpect(jsonPath("$.priority").value("HIGH"))
            .andReturn().getResponse().getContentAsString();

        String caseId = json.readTree(createdJson).get("id").asText();

        // Idempotent retry returns same case
        String retryJson = mvc.perform(post("/api/v1/support/cases")
                .header("Authorization", "Bearer " + passenger1Token)
                .header("Idempotency-Key", idemKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(retryJson).get("id").asText()).isEqualTo(caseId);

        mvc.perform(post("/api/v1/support/cases")
                .header("Authorization", "Bearer " + passenger1Token)
                .header("Idempotency-Key", idemKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"category\":\"PAYMENT_ISSUE\",\"subject\":\"Different case\",\"description\":\"Different content\"}"))
            .andExpect(status().isConflict());

        // Other passenger cannot view or add notes
        mvc.perform(get("/api/v1/support/cases/" + caseId)
                .header("Authorization", "Bearer " + passenger2Token))
            .andExpect(status().isForbidden());

        // Passenger cannot add internal note or assign/resolve
        mvc.perform(post("/api/v1/support/cases/" + caseId + "/notes")
                .header("Authorization", "Bearer " + passenger1Token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"internal\",\"internalOnly\":true}"))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/support/cases/" + caseId + "/assign")
                .header("Authorization", "Bearer " + passenger1Token))
            .andExpect(status().isForbidden());

        // Support agent assigns, adds internal + public notes, and resolves
        mvc.perform(post("/api/v1/support/cases/" + caseId + "/assign")
                .header("Authorization", "Bearer " + supportToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.assignedAgentId").value(supportAgent.toString()));

        mvc.perform(post("/api/v1/support/cases/" + caseId + "/notes")
                .header("Authorization", "Bearer " + supportToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"Internal investigation\",\"internalOnly\":true}"))
            .andExpect(status().isCreated());

        mvc.perform(post("/api/v1/support/cases/" + caseId + "/notes")
                .header("Authorization", "Bearer " + supportToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"We are reviewing your case\",\"internalOnly\":false}"))
            .andExpect(status().isCreated());

        // Passenger sees only public note
        String passengerView = mvc.perform(get("/api/v1/support/cases/" + caseId)
                .header("Authorization", "Bearer " + passenger1Token))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode passengerNotes = json.readTree(passengerView).get("notes");
        assertThat(passengerNotes).hasSize(1);
        assertThat(passengerNotes.get(0).get("note").asText()).isEqualTo("We are reviewing your case");

        // Resolve and close
        mvc.perform(post("/api/v1/support/cases/" + caseId + "/resolve")
                .header("Authorization", "Bearer " + supportToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"resolutionNote\":\"Refund issued\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("RESOLVED"));

        mvc.perform(post("/api/v1/support/cases/" + caseId + "/close")
                .header("Authorization", "Bearer " + passenger1Token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CLOSED"));

        // Admin audit logs accessible only to ADMIN
        mvc.perform(get("/api/v1/admin/audit-logs?targetType=SUPPORT_CASE&targetId=" + caseId)
                .header("Authorization", "Bearer " + supportToken))
            .andExpect(status().isForbidden());

        String auditJson = mvc.perform(get("/api/v1/admin/audit-logs?targetType=SUPPORT_CASE&targetId=" + caseId)
                .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(auditJson).size()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void adminAndSupportRideListingTimelineAndOwnershipEnforced() throws Exception {
        UUID rideId = UUID.randomUUID();
        UUID estimateId = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO rides (
                id, passenger_id, estimate_id, category, pickup_latitude, pickup_longitude,
                destination_latitude, destination_longitude, estimated_distance_meters,
                estimated_duration_seconds, estimated_total_paise, currency, pricing_version,
                estimate_breakdown_json, estimate_expires_at, status, created_at, updated_at
            ) VALUES (?, ?, ?, 'MINI', 13.082700, 80.270700, 13.060400, 80.249600, 4200,
                      720, 11400, 'INR', 'v1', '{}', DATEADD('MINUTE', 10, CURRENT_TIMESTAMP), 'REQUESTED', now(), now())
            """,
            rideId, passenger1, estimateId
        );
        jdbc.update(
            """
            INSERT INTO ride_audit_events (id, ride_id, actor_id, action, from_status, to_status, reason, correlation_id, created_at)
            VALUES (?, ?, ?, 'RIDE_CREATED', NULL, 'REQUESTED', 'initial request', 'corr-r7', now())
            """,
            UUID.randomUUID(), rideId, passenger1
        );

        // Unrelated passenger cannot open a support case against another passenger's ride
        mvc.perform(post("/api/v1/support/cases")
                .header("Authorization", "Bearer " + passenger2Token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "rideId": "%s",
                      "category": "RIDE_ISSUE",
                      "subject": "Wrong ride",
                      "description": "Not my ride"
                    }
                    """.formatted(rideId)))
            .andExpect(status().isForbidden());

        // Unknown ride returns 404
        mvc.perform(post("/api/v1/support/cases")
                .header("Authorization", "Bearer " + passenger1Token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "rideId": "%s",
                      "category": "RIDE_ISSUE",
                      "subject": "Missing ride",
                      "description": "Does not exist"
                    }
                    """.formatted(UUID.randomUUID())))
            .andExpect(status().isNotFound());

        // Owning passenger can open a support case for their ride
        mvc.perform(post("/api/v1/support/cases")
                .header("Authorization", "Bearer " + passenger1Token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "rideId": "%s",
                      "category": "RIDE_ISSUE",
                      "subject": "Driver delayed",
                      "description": "Waited 15 minutes"
                    }
                    """.formatted(rideId)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.rideId").value(rideId.toString()));

        // RBAC on /admin/rides and /support/rides
        mvc.perform(get("/api/v1/admin/rides")
                .header("Authorization", "Bearer " + passenger1Token))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/rides")
                .header("Authorization", "Bearer " + supportToken))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/support/rides")
                .header("Authorization", "Bearer " + passenger1Token))
            .andExpect(status().isForbidden());

        // Support and Admin can list rides with filters and inspect timeline
        mvc.perform(get("/api/v1/support/rides?status=REQUESTED&passengerId=" + passenger1)
                .header("Authorization", "Bearer " + supportToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(rideId.toString()))
            .andExpect(jsonPath("$.pagination.totalElements").value(1));

        mvc.perform(get("/api/v1/admin/rides?status=REQUESTED")
                .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(rideId.toString()));

        mvc.perform(get("/api/v1/support/rides/" + rideId + "/timeline")
                .header("Authorization", "Bearer " + supportToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.rideId").value(rideId.toString()))
            .andExpect(jsonPath("$.currentStatus").value("REQUESTED"))
            .andExpect(jsonPath("$.entries[0].source").value("RIDE_AUDIT"));

        mvc.perform(get("/api/v1/admin/rides/" + rideId + "/timeline")
                .header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.entries[0].eventType").value("RIDE_CREATED"));
    }
}
