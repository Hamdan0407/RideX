package com.ridex.gateway.operations;

import com.ridex.gateway.operations.OperationsModels.*;
import com.ridex.gateway.ride.RideRateLimiter;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class OperationsController {
    private final OperationsService operations;
    private final RideRateLimiter rateLimiter;

    public OperationsController(OperationsService operations, RideRateLimiter rateLimiter) {
        this.operations = operations;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/support/cases")
    public ResponseEntity<SupportCaseResponse> createCase(
        Authentication auth,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        @Valid @RequestBody CreateSupportCaseRequest req
    ) {
        SupportCaseResponse created = operations.createSupportCase(userId(auth), role(auth), req, idempotencyKey);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/support/cases")
    public List<SupportCaseResponse> listCases(
        Authentication auth,
        @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "50") int limit
    ) {
        return operations.listSupportCases(userId(auth), role(auth), status, limit);
    }

    @GetMapping("/support/cases/{caseId}")
    public SupportCaseResponse getCase(Authentication auth, @PathVariable UUID caseId) {
        return operations.getSupportCase(userId(auth), role(auth), caseId);
    }

    @PostMapping("/support/cases/{caseId}/notes")
    public ResponseEntity<SupportCaseNoteResponse> addNote(
        Authentication auth,
        @PathVariable UUID caseId,
        @Valid @RequestBody AddCaseNoteRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(operations.addCaseNote(userId(auth), role(auth), caseId, req));
    }

    @PostMapping("/support/cases/{caseId}/assign")
    public SupportCaseResponse assignCase(
        Authentication auth,
        @PathVariable UUID caseId,
        @RequestBody(required = false) AssignSupportCaseRequest req
    ) {
        return operations.assignSupportCase(userId(auth), role(auth), caseId, req);
    }

    @PostMapping("/support/cases/{caseId}/resolve")
    public SupportCaseResponse resolveCase(
        Authentication auth,
        @PathVariable UUID caseId,
        @Valid @RequestBody ResolveSupportCaseRequest req
    ) {
        return operations.resolveSupportCase(userId(auth), role(auth), caseId, req);
    }

    @PostMapping("/support/cases/{caseId}/close")
    public SupportCaseResponse closeCase(Authentication auth, @PathVariable UUID caseId) {
        return operations.closeSupportCase(userId(auth), role(auth), caseId);
    }

    @GetMapping("/admin/audit-logs")
    public List<AuditLogResponse> listAuditLogs(
        @RequestParam(required = false) String targetType,
        @RequestParam(required = false) String targetId,
        @RequestParam(defaultValue = "50") int limit
    ) {
        return operations.listAuditLogs(targetType, targetId, limit);
    }

    @GetMapping("/admin/rides")
    public AdminRidePageResponse listAdminRides(
        Authentication auth,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) UUID passengerId,
        @RequestParam(required = false) UUID driverId,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        UUID actor = userId(auth);
        rateLimiter.check(actor, "admin_rides", 30);
        return operations.listAdminRides(actor, role(auth), status, passengerId, driverId, page, size);
    }

    @GetMapping("/support/rides")
    public AdminRidePageResponse listSupportRides(
        Authentication auth,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) UUID passengerId,
        @RequestParam(required = false) UUID driverId,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        UUID actor = userId(auth);
        rateLimiter.check(actor, "support_rides", 30);
        return operations.listAdminRides(actor, role(auth), status, passengerId, driverId, page, size);
    }

    @GetMapping("/admin/rides/{rideId}/timeline")
    public AdminRideTimelineResponse getAdminRideTimeline(Authentication auth, @PathVariable UUID rideId) {
        return operations.getAdminRideTimeline(userId(auth), role(auth), rideId);
    }

    @GetMapping("/support/rides/{rideId}/timeline")
    public AdminRideTimelineResponse getSupportRideTimeline(Authentication auth, @PathVariable UUID rideId) {
        return operations.getAdminRideTimeline(userId(auth), role(auth), rideId);
    }

    private static UUID userId(Authentication auth) {
        return UUID.fromString(auth.getName());
    }

    private static String role(Authentication auth) {
        return auth.getAuthorities().stream()
            .map(a -> a.getAuthority().replaceFirst("^ROLE_", ""))
            .findFirst()
            .orElse("PASSENGER");
    }
}
