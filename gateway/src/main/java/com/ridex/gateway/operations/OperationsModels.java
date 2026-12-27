package com.ridex.gateway.operations;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OperationsModels {
    private OperationsModels() {}

    public record CreateSupportCaseRequest(
        UUID rideId,
        @NotBlank @Size(max = 64) String category,
        @NotBlank @Size(max = 200) String subject,
        @NotBlank @Size(max = 4000) String description,
        @Size(max = 16) String priority
    ) {}

    public record AddCaseNoteRequest(
        @NotBlank @Size(max = 4000) String note,
        boolean internalOnly
    ) {}

    public record AssignSupportCaseRequest(
        UUID assignedAgentId
    ) {}

    public record ResolveSupportCaseRequest(
        @NotBlank @Size(max = 2000) String resolutionNote
    ) {}

    public record SupportCaseNoteResponse(
        UUID id,
        UUID caseId,
        UUID authorUserId,
        String authorRole,
        String note,
        boolean internalOnly,
        Instant createdAt
    ) {}

    public record SupportCaseResponse(
        UUID id,
        UUID reporterUserId,
        String reporterRole,
        UUID rideId,
        String category,
        String subject,
        String description,
        String status,
        String priority,
        UUID assignedAgentId,
        String resolutionNote,
        Instant createdAt,
        Instant updatedAt,
        Instant resolvedAt,
        Instant closedAt,
        List<SupportCaseNoteResponse> notes
    ) {}

    public record AuditLogResponse(
        UUID id,
        UUID actorUserId,
        String actorRole,
        String action,
        String targetType,
        String targetId,
        String details,
        String correlationId,
        Instant createdAt
    ) {}

    public record TimelineEntryResponse(
        String source,
        String eventType,
        String summary,
        Instant occurredAt
    ) {}

    public record AdminRideTimelineResponse(
        UUID rideId,
        String currentStatus,
        List<TimelineEntryResponse> entries
    ) {}

    public record AdminRideSummaryResponse(
        UUID id,
        UUID passengerId,
        UUID driverId,
        String category,
        String status,
        long estimatedTotalPaise,
        Long finalTotalPaise,
        String currency,
        Instant createdAt,
        Instant updatedAt
    ) {}

    public record PaginationResponse(
        int page,
        int size,
        long totalElements,
        long totalPages
    ) {}

    public record AdminRidePageResponse(
        List<AdminRideSummaryResponse> items,
        PaginationResponse pagination
    ) {}
}
