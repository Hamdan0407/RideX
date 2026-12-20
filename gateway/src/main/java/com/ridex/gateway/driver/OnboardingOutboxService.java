package com.ridex.gateway.driver;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.OffsetDateTime;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;

/** Persists an onboarding event for post-commit delivery. Broker delivery is intentionally a separate adapter. */
@Service
public class OnboardingOutboxService {
    private final JdbcTemplate db; private final ObjectMapper mapper; private final OnboardingEventSigner signer;
    public OnboardingOutboxService(JdbcTemplate db,ObjectMapper mapper,OnboardingEventSigner signer) { this.db = db; this.mapper=mapper;this.signer=signer; }

    @Transactional
    public UUID enqueue(UUID aggregateId, String aggregateType, String eventType, String topic,
                        String correlationId, String payload) {
        UUID eventId = UUID.randomUUID();
        String resolvedCorrelation=correlationId==null||correlationId.isBlank()?org.slf4j.MDC.get("correlationId"):correlationId;
        if(resolvedCorrelation==null||resolvedCorrelation.isBlank())resolvedCorrelation=UUID.randomUUID().toString();
        String causationId=org.slf4j.MDC.get("causationId");
        if(causationId==null||causationId.isBlank())causationId=UUID.randomUUID().toString();
        String envelope;
        try { var node=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(Map.ofEntries(Map.entry("eventId",eventId.toString()),Map.entry("eventType",eventType),Map.entry("eventVersion","1"),Map.entry("topic",topic),Map.entry("producer","driver-service"),Map.entry("consumers",new String[]{"driver-audit-projection"}),Map.entry("correlationId",resolvedCorrelation),Map.entry("causationId",causationId),Map.entry("aggregateId",aggregateId.toString()),Map.entry("aggregateType",aggregateType),Map.entry("occurredAt",OffsetDateTime.now().toString()),Map.entry("partitionKey",aggregateId.toString()),Map.entry("data",mapper.readTree(payload))));node.put("signature",signer.sign(node));envelope=mapper.writeValueAsString(node); }
        catch(Exception e) { throw new IllegalArgumentException("invalid event payload",e); }
        db.update("insert into onboarding_outbox(id,event_id,event_type,event_version,topic,aggregate_id,aggregate_type,partition_key,correlation_id,payload,created_at) values(?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), eventId, eventType, "1", topic, aggregateId, aggregateType,
                aggregateId.toString(), resolvedCorrelation, envelope, OffsetDateTime.now());
        return eventId;
    }
}
