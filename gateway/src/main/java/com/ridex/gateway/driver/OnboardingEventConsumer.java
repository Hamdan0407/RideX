package com.ridex.gateway.driver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;

@Component
@ConditionalOnProperty(name="ridex.onboarding.consumer-enabled",havingValue="true",matchIfMissing=true)
public class OnboardingEventConsumer {
    private final ObjectMapper mapper;
    private final OnboardingInbox inbox;
    private final JdbcTemplate db;
    private final OnboardingEventSigner signer;

    public OnboardingEventConsumer(ObjectMapper mapper,OnboardingInbox inbox,JdbcTemplate db,OnboardingEventSigner signer) {
        this.mapper=mapper; this.inbox=inbox; this.db=db;this.signer=signer;
    }

    @KafkaListener(topics="${ridex.onboarding.topic:ridex.driver.v1}",groupId="${ridex.onboarding.consumer-group:ridex-onboarding-audit-v1}")
    public void receive(ConsumerRecord<String,String> record) throws Exception {
        JsonNode event=mapper.readTree(record.value());
        if(event==null||!signer.valid(event))throw new IllegalArgumentException("unauthorized onboarding event");
        if (event==null || !event.isObject() || !"1".equals(event.path("eventVersion").asText())
                || !record.topic().equals(event.path("topic").asText())
                || !"driver-service".equals(event.path("producer").asText())
                || !record.key().equals(event.path("partitionKey").asText())
                || !event.path("aggregateId").asText().equals(event.path("partitionKey").asText())
                || !event.hasNonNull("data") || !event.hasNonNull("eventType"))
            throw new IllegalArgumentException("invalid onboarding event envelope");
        validateContract(event);
        UUID eventId=UUID.fromString(event.path("eventId").asText());
        String type=event.path("eventType").asText();
        String correlation=event.path("correlationId").asText();
        String causation=event.path("causationId").asText();
        inbox.consumeOnce(eventId,()->db.update(
            "insert into onboarding_event_receipts(event_id,event_type,correlation_id,causation_id,received_at) values(?,?,?,?,?)",
            eventId,type,correlation,causation,OffsetDateTime.now()));
    }
    private void validateContract(JsonNode event) {
        String type=event.path("eventType").asText();
        JsonNode data=event.path("data");
        boolean vehicle=type.startsWith("Vehicle");
        if(!event.path("consumers").isArray() || event.path("consumers").size()!=1
                || !"driver-audit-projection".equals(event.path("consumers").get(0).asText())
                || event.path("correlationId").asText().isBlank() || event.path("causationId").asText().isBlank() || !data.isObject())
            throw new IllegalArgumentException("invalid onboarding event contract");
        for(String forbidden:new String[]{"storageKey","password","phone","email","legalName","rawDocument"})
            if(data.has(forbidden))throw new IllegalArgumentException("sensitive onboarding event payload");
        UUID.fromString(event.path("eventId").asText());
        UUID.fromString(event.path("aggregateId").asText());
        UUID.fromString(data.path("driverId").asText());
        OffsetDateTime.parse(event.path("occurredAt").asText());
        if(!event.path("aggregateType").asText().equals(vehicle?"Vehicle":"Driver"))
            throw new IllegalArgumentException("invalid aggregate type");
        if(vehicle) {
            if(!event.path("aggregateId").asText().equals(data.path("vehicleId").asText()))
                throw new IllegalArgumentException("invalid vehicle aggregate");
        } else if(!event.path("aggregateId").asText().equals(data.path("driverId").asText()))
            throw new IllegalArgumentException("invalid driver aggregate");
        switch(type) {
            case "DriverRegistered" -> UUID.fromString(data.path("userId").asText());
            case "DriverProfileUpdated" -> UUID.fromString(data.path("userId").asText());
            case "DriverDocumentsSubmitted" -> {
                UUID.fromString(data.path("documentId").asText());
                if(!data.path("documentTypes").isArray() || data.path("documentTypes").isEmpty())
                    throw new IllegalArgumentException("missing document types");
            }
            case "DriverDocumentApproved","DriverDocumentRejected","DriverDocumentDeleted" -> UUID.fromString(data.path("documentId").asText());
            case "VehicleRegistered" -> {
                if(!java.util.Set.of("BIKE","MINI","SEDAN").contains(data.path("category").asText()))
                    throw new IllegalArgumentException("invalid vehicle category");
            }
            case "VehicleApproved","VehicleRejected","DriverApproved","DriverRejected","DriverOnline","DriverOffline" -> { }
            case "DriverLocationUpdated" -> OffsetDateTime.parse(data.path("locationAt").asText());
            default -> throw new IllegalArgumentException("unsupported onboarding event type");
        }
    }
}

@Configuration
@EnableKafka
class OnboardingConsumerConfiguration {
    @Bean
    DefaultErrorHandler onboardingErrorHandler(KafkaTemplate<String,String> template) {
        var recoverer=new DeadLetterPublishingRecoverer(template,
            (record,error)->new TopicPartition(record.topic()+".dlq.v1",record.partition()));
        var handler=new DefaultErrorHandler(recoverer,new FixedBackOff(100,2));
        handler.setBackOffFunction((record,error)->{
            for(Throwable cause=error;cause!=null;cause=cause.getCause())
                if(cause instanceof org.springframework.dao.DataAccessException || cause instanceof java.sql.SQLException)
                    return new FixedBackOff(1000,FixedBackOff.UNLIMITED_ATTEMPTS);
            return null;
        });
        return handler;
    }
}
