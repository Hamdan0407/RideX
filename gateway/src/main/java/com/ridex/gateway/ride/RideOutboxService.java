package com.ridex.gateway.ride;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class RideOutboxService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final RideEventSigner signer;
    public RideOutboxService(JdbcTemplate db,ObjectMapper json,RideEventSigner signer){this.db=db;this.json=json;this.signer=signer;}
    public UUID enqueue(UUID rideId,String eventType,String correlationId,String causationId,Map<String,Object> data){
        try {
            UUID eventId=UUID.randomUUID();
            ObjectNode node=(ObjectNode)json.valueToTree(Map.ofEntries(
                Map.entry("eventId",eventId.toString()),Map.entry("eventType",eventType),Map.entry("eventVersion","1"),
                Map.entry("topic","ridex.ride.v1"),Map.entry("producer","ride-service"),
                Map.entry("consumers",new String[]{"ride-audit-projection"}),
                Map.entry("correlationId",correlationId),Map.entry("causationId",causationId),
                Map.entry("aggregateId",rideId.toString()),Map.entry("aggregateType","Ride"),
                Map.entry("occurredAt",OffsetDateTime.now(ZoneOffset.UTC).toString()),
                Map.entry("partitionKey",rideId.toString()),Map.entry("data",data)));
            node.put("signature",signer.sign(node));
            db.update("insert into ride_outbox(id,event_id,event_type,topic,aggregate_id,partition_key,payload,created_at) values(?,?,?,?,?,?,?,?)",
                UUID.randomUUID(),eventId,eventType,"ridex.ride.v1",rideId,rideId.toString(),json.writeValueAsString(node),OffsetDateTime.now(ZoneOffset.UTC));
            return eventId;
        }catch(com.fasterxml.jackson.core.JsonProcessingException error){throw new IllegalStateException("ride event serialization failed",error);}
    }
}
