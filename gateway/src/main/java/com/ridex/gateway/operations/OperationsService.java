package com.ridex.gateway.operations;

import com.ridex.gateway.operations.OperationsModels.*;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
public class OperationsService {
    private static final Set<String> ALLOWED_PRIORITIES = Set.of("LOW", "NORMAL", "HIGH", "URGENT");
    private final JdbcTemplate jdbc;

    public OperationsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public SupportCaseResponse createSupportCase(UUID userId, String role, CreateSupportCaseRequest req, String idempotencyKey) {
        String normalizedKey = (idempotencyKey == null || idempotencyKey.isBlank()) ? null : idempotencyKey.trim();
        if (normalizedKey != null) {
            List<UUID> existing = jdbc.query(
                "SELECT id FROM support_cases WHERE reporter_user_id = ? AND idempotency_key = ?",
                (rs, rowNum) -> UUID.fromString(rs.getString("id")),
                userId, normalizedKey
            );
            if (!existing.isEmpty()) {
                SupportCaseResponse saved = getSupportCase(userId, role, existing.get(0));
                if (!Objects.equals(saved.rideId(), req.rideId())
                    || !saved.category().equals(req.category().trim())
                    || !saved.subject().equals(req.subject().trim())
                    || !saved.description().equals(req.description().trim())) {
                    throw new IllegalStateException("Idempotency key used for different case details");
                }
                return saved;
            }
        }

        if (req.rideId() != null && !isStaffRole(role)) {
            verifyRideAccess(userId, req.rideId());
        }

        String priority = (req.priority() == null || req.priority().isBlank())
            ? "NORMAL"
            : req.priority().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_PRIORITIES.contains(priority)) {
            throw new IllegalArgumentException("Invalid priority: " + priority);
        }

        UUID caseId = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO support_cases (id, reporter_user_id, reporter_role, ride_id, category, subject, description, status, priority, idempotency_key)
            VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?, ?)
            """,
            caseId, userId, role, req.rideId(), req.category().trim(), req.subject().trim(), req.description().trim(), priority, normalizedKey
        );

        recordAudit(userId, role, "SUPPORT_CASE_CREATED", "SUPPORT_CASE", caseId.toString(), "category=" + req.category().trim());
        return getSupportCase(userId, role, caseId);
    }

    public List<SupportCaseResponse> listSupportCases(UUID userId, String role, String status, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 100));
        boolean isStaff = isStaffRole(role);
        String normalizedStatus = (status == null || status.isBlank()) ? null : status.trim().toUpperCase(Locale.ROOT);

        StringBuilder sql = new StringBuilder("SELECT * FROM support_cases WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (!isStaff) {
            sql.append(" AND reporter_user_id = ?");
            params.add(userId);
        }
        if (normalizedStatus != null) {
            sql.append(" AND status = ?");
            params.add(normalizedStatus);
        }
        sql.append(" ORDER BY created_at DESC LIMIT ?");
        params.add(boundedLimit);

        return jdbc.query(sql.toString(), (rs, rowNum) -> mapCase(rs, List.of()), params.toArray());
    }

    public SupportCaseResponse getSupportCase(UUID userId, String role, UUID caseId) {
        List<SupportCaseResponse> cases = jdbc.query(
            "SELECT * FROM support_cases WHERE id = ?",
            (rs, rowNum) -> mapCase(rs, List.of()),
            caseId
        );
        if (cases.isEmpty()) {
            throw new NoSuchElementException("Support case not found");
        }
        SupportCaseResponse found = cases.get(0);
        boolean isStaff = isStaffRole(role);
        if (!isStaff && !found.reporterUserId().equals(userId)) {
            throw new AccessDeniedException("Not authorized to view this support case");
        }

        List<SupportCaseNoteResponse> notes = jdbc.query(
            isStaff
                ? "SELECT * FROM support_case_notes WHERE case_id = ? ORDER BY created_at ASC"
                : "SELECT * FROM support_case_notes WHERE case_id = ? AND internal_only = FALSE ORDER BY created_at ASC",
            (rs, rowNum) -> new SupportCaseNoteResponse(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("case_id")),
                UUID.fromString(rs.getString("author_user_id")),
                rs.getString("author_role"),
                rs.getString("note"),
                rs.getBoolean("internal_only"),
                toInstant(rs.getTimestamp("created_at"))
            ),
            caseId
        );

        return new SupportCaseResponse(
            found.id(), found.reporterUserId(), found.reporterRole(), found.rideId(),
            found.category(), found.subject(), found.description(), found.status(),
            found.priority(), found.assignedAgentId(), found.resolutionNote(),
            found.createdAt(), found.updatedAt(), found.resolvedAt(), found.closedAt(),
            notes
        );
    }

    @Transactional
    public SupportCaseNoteResponse addCaseNote(UUID userId, String role, UUID caseId, AddCaseNoteRequest req) {
        SupportCaseResponse existing = getSupportCase(userId, role, caseId);
        if ("CLOSED".equals(existing.status())) {
            throw new IllegalStateException("Cannot add notes to a closed support case");
        }
        boolean isStaff = isStaffRole(role);
        if (req.internalOnly() && !isStaff) {
            throw new AccessDeniedException("Only staff can add internal notes");
        }

        UUID noteId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO support_case_notes (id, case_id, author_user_id, author_role, note, internal_only) VALUES (?, ?, ?, ?, ?, ?)",
            noteId, caseId, userId, role, req.note().trim(), req.internalOnly()
        );
        jdbc.update("UPDATE support_cases SET updated_at = now() WHERE id = ?", caseId);
        recordAudit(userId, role, "SUPPORT_CASE_NOTE_ADDED", "SUPPORT_CASE", caseId.toString(), "internalOnly=" + req.internalOnly());

        return jdbc.queryForObject(
            "SELECT * FROM support_case_notes WHERE id = ?",
            (rs, rowNum) -> new SupportCaseNoteResponse(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("case_id")),
                UUID.fromString(rs.getString("author_user_id")),
                rs.getString("author_role"),
                rs.getString("note"),
                rs.getBoolean("internal_only"),
                toInstant(rs.getTimestamp("created_at"))
            ),
            noteId
        );
    }

    @Transactional
    public SupportCaseResponse assignSupportCase(UUID actorId, String role, UUID caseId, AssignSupportCaseRequest req) {
        SupportCaseResponse existing = getSupportCase(actorId, role, caseId);
        if ("CLOSED".equals(existing.status())) {
            throw new IllegalStateException("Cannot assign a closed support case");
        }
        UUID assignee = (req != null && req.assignedAgentId() != null) ? req.assignedAgentId() : actorId;
        jdbc.update(
            "UPDATE support_cases SET assigned_agent_id = ?, status = CASE WHEN status = 'OPEN' THEN 'IN_PROGRESS' ELSE status END, updated_at = now() WHERE id = ?",
            assignee, caseId
        );
        recordAudit(actorId, role, "SUPPORT_CASE_ASSIGNED", "SUPPORT_CASE", caseId.toString(), "assignedAgentId=" + assignee);
        return getSupportCase(actorId, role, caseId);
    }

    @Transactional
    public SupportCaseResponse resolveSupportCase(UUID actorId, String role, UUID caseId, ResolveSupportCaseRequest req) {
        SupportCaseResponse existing = getSupportCase(actorId, role, caseId);
        if ("CLOSED".equals(existing.status())) {
            throw new IllegalStateException("Support case is already closed");
        }
        jdbc.update(
            "UPDATE support_cases SET status = 'RESOLVED', resolution_note = ?, resolved_at = now(), updated_at = now() WHERE id = ?",
            req.resolutionNote().trim(), caseId
        );
        recordAudit(actorId, role, "SUPPORT_CASE_RESOLVED", "SUPPORT_CASE", caseId.toString(), null);
        return getSupportCase(actorId, role, caseId);
    }

    @Transactional
    public SupportCaseResponse closeSupportCase(UUID actorId, String role, UUID caseId) {
        SupportCaseResponse existing = getSupportCase(actorId, role, caseId);
        if ("CLOSED".equals(existing.status())) {
            return existing;
        }
        jdbc.update(
            "UPDATE support_cases SET status = 'CLOSED', closed_at = now(), updated_at = now() WHERE id = ?",
            caseId
        );
        recordAudit(actorId, role, "SUPPORT_CASE_CLOSED", "SUPPORT_CASE", caseId.toString(), null);
        return getSupportCase(actorId, role, caseId);
    }

    public List<AuditLogResponse> listAuditLogs(String targetType, String targetId, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        StringBuilder sql = new StringBuilder("SELECT * FROM ops_audit_logs WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (targetType != null && !targetType.isBlank()) {
            sql.append(" AND target_type = ?");
            params.add(targetType.trim().toUpperCase(Locale.ROOT));
        }
        if (targetId != null && !targetId.isBlank()) {
            sql.append(" AND target_id = ?");
            params.add(targetId.trim());
        }
        sql.append(" ORDER BY created_at DESC LIMIT ?");
        params.add(boundedLimit);

        return jdbc.query(
            sql.toString(),
            (rs, rowNum) -> new AuditLogResponse(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("actor_user_id")),
                rs.getString("actor_role"),
                rs.getString("action"),
                rs.getString("target_type"),
                rs.getString("target_id"),
                rs.getString("details"),
                rs.getString("correlation_id"),
                toInstant(rs.getTimestamp("created_at"))
            ),
            params.toArray()
        );
    }

    @Transactional
    public AdminRidePageResponse listAdminRides(
        UUID actorId,
        String role,
        String status,
        UUID passengerId,
        UUID driverId,
        int page,
        int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Invalid page or size");
        }
        String normalizedStatus = (status == null || status.isBlank()) ? null : status.trim().toUpperCase(Locale.ROOT);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (normalizedStatus != null) {
            where.append(" AND status = ?");
            params.add(normalizedStatus);
        }
        if (passengerId != null) {
            where.append(" AND passenger_id = ?");
            params.add(passengerId);
        }
        if (driverId != null) {
            where.append(" AND driver_id = ?");
            params.add(driverId);
        }

        Long totalObj = jdbc.queryForObject("SELECT COUNT(*) FROM rides" + where, Long.class, params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        List<AdminRideSummaryResponse> items = jdbc.query(
            "SELECT id, passenger_id, driver_id, category, status, estimated_total_paise, final_total_paise, currency, created_at, updated_at FROM rides"
                + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
            (rs, rowNum) -> {
                String driverStr = rs.getString("driver_id");
                Number finalPaise = (Number) rs.getObject("final_total_paise");
                return new AdminRideSummaryResponse(
                    UUID.fromString(rs.getString("id")),
                    UUID.fromString(rs.getString("passenger_id")),
                    driverStr == null ? null : UUID.fromString(driverStr),
                    rs.getString("category"),
                    rs.getString("status"),
                    rs.getLong("estimated_total_paise"),
                    finalPaise == null ? null : finalPaise.longValue(),
                    rs.getString("currency"),
                    toInstant(rs.getTimestamp("created_at")),
                    toInstant(rs.getTimestamp("updated_at"))
                );
            },
            pageParams.toArray()
        );

        recordAudit(actorId, role, "ADMIN_RIDES_VIEWED", "RIDE", "LIST", "page=" + page + ",size=" + size);
        long totalPages = total == 0 ? 0L : (total + size - 1) / size;
        return new AdminRidePageResponse(items, new PaginationResponse(page, size, total, totalPages));
    }

    @Transactional
    public AdminRideTimelineResponse getAdminRideTimeline(UUID actorId, String role, UUID rideId) {
        List<String> statuses = jdbc.query(
            "SELECT status FROM rides WHERE id = ?",
            (rs, rowNum) -> rs.getString("status"),
            rideId
        );
        if (statuses.isEmpty()) {
            throw new NoSuchElementException("Ride not found");
        }

        List<TimelineEntryResponse> entries = new ArrayList<>();
        entries.addAll(jdbc.query(
            "SELECT action, from_status, to_status, reason, created_at FROM ride_audit_events WHERE ride_id = ? ORDER BY created_at ASC",
            (rs, rowNum) -> {
                String action = rs.getString("action");
                String fromStatus = rs.getString("from_status");
                String toStatus = rs.getString("to_status");
                String reason = rs.getString("reason");
                StringBuilder summary = new StringBuilder("Ride ").append(action);
                if (fromStatus != null || toStatus != null) {
                    summary.append(" (").append(fromStatus == null ? "-" : fromStatus)
                        .append(" -> ").append(toStatus == null ? "-" : toStatus).append(")");
                }
                if (reason != null && !reason.isBlank()) {
                    summary.append(": ").append(reason);
                }
                return new TimelineEntryResponse(
                    "RIDE_AUDIT",
                    action,
                    summary.toString(),
                    toInstant(rs.getTimestamp("created_at"))
                );
            },
            rideId
        ));
        entries.addAll(jdbc.query(
            "SELECT action, actor_role, created_at FROM ops_audit_logs WHERE target_type = 'RIDE' AND target_id = ? ORDER BY created_at ASC",
            (rs, rowNum) -> new TimelineEntryResponse(
                "OPS_AUDIT",
                rs.getString("action"),
                "Ops action by " + rs.getString("actor_role"),
                toInstant(rs.getTimestamp("created_at"))
            ),
            rideId.toString()
        ));
        entries.sort(Comparator.comparing(TimelineEntryResponse::occurredAt));

        recordAudit(actorId, role, "RIDE_TIMELINE_VIEWED", "RIDE", rideId.toString(), null);
        return new AdminRideTimelineResponse(rideId, statuses.get(0), entries);
    }

    private void verifyRideAccess(UUID userId, UUID rideId) {
        List<UUID[]> owners = jdbc.query(
            "SELECT passenger_id, driver_id FROM rides WHERE id = ?",
            (rs, rowNum) -> {
                String driverStr = rs.getString("driver_id");
                return new UUID[]{
                    UUID.fromString(rs.getString("passenger_id")),
                    driverStr == null ? null : UUID.fromString(driverStr)
                };
            },
            rideId
        );
        if (owners.isEmpty()) {
            throw new NoSuchElementException("Ride not found");
        }
        UUID[] pair = owners.get(0);
        if (!userId.equals(pair[0]) && !userId.equals(pair[1])) {
            throw new AccessDeniedException("Not authorized to open a support case for this ride");
        }
    }

    public void recordAudit(UUID actorUserId, String actorRole, String action, String targetType, String targetId, String details) {
        jdbc.update(
            "INSERT INTO ops_audit_logs (id, actor_user_id, actor_role, action, target_type, target_id, details, correlation_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            UUID.randomUUID(), actorUserId, actorRole, action, targetType, targetId, details, MDC.get("correlationId")
        );
    }

    private static boolean isStaffRole(String role) {
        return "ADMIN".equals(role) || "SUPPORT_AGENT".equals(role);
    }

    private static SupportCaseResponse mapCase(java.sql.ResultSet rs, List<SupportCaseNoteResponse> notes) throws java.sql.SQLException {
        String rideIdStr = rs.getString("ride_id");
        String assignedStr = rs.getString("assigned_agent_id");
        return new SupportCaseResponse(
            UUID.fromString(rs.getString("id")),
            UUID.fromString(rs.getString("reporter_user_id")),
            rs.getString("reporter_role"),
            rideIdStr == null ? null : UUID.fromString(rideIdStr),
            rs.getString("category"),
            rs.getString("subject"),
            rs.getString("description"),
            rs.getString("status"),
            rs.getString("priority"),
            assignedStr == null ? null : UUID.fromString(assignedStr),
            rs.getString("resolution_note"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("updated_at")),
            toInstant(rs.getTimestamp("resolved_at")),
            toInstant(rs.getTimestamp("closed_at")),
            notes
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
