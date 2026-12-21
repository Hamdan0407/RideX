package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ridex.gateway.engagement.Release6Events;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class Release6EventContractTests {
    @Autowired Release6Events events;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;

    @Test void envelopeContractSignatureDedupAndTamperRejection() throws Exception {
        UUID payment=UUID.randomUUID();
        UUID id=events.enqueue("finance",payment,"PaymentInitiated","contract-correlation",
            Map.of("paymentId",payment.toString(),"rideId",UUID.randomUUID().toString(),"status","PENDING","amountPaise",100));
        String payload=db.queryForObject("select payload from release6_outbox where event_id=?",String.class,id);
        var node=json.readTree(payload);
        assertThat(node.path("eventId").asText()).isEqualTo(id.toString());
        assertThat(node.path("eventVersion").asText()).isEqualTo("1");
        assertThat(node.path("topic").asText()).isEqualTo("ridex.finance.v1");
        assertThat(node.path("producer").asText()).isEqualTo("finance-service");
        assertThat(node.path("consumers").get(0).asText()).isEqualTo("finance-audit-projection");
        assertThat(node.path("aggregateId").asText()).isEqualTo(payment.toString());
        assertThat(node.path("partitionKey").asText()).isEqualTo(payment.toString());
        assertThat(node.path("causationId").asText()).isEqualTo(payment.toString());
        assertThat(node.path("correlationId").asText()).isEqualTo("contract-correlation");
        assertThat(events.valid(node)).isTrue();
        var record=new ConsumerRecord<String,String>("ridex.finance.v1",0,0,payment.toString(),payload);
        events.receive(record);events.receive(record);
        assertThat(db.queryForObject("select count(*) from release6_event_receipts where event_id=?",Integer.class,id)).isEqualTo(1);
        ObjectNode extended=(ObjectNode)node.deepCopy();extended.put("optionalFutureField",true);
        assertThatThrownBy(()->events.receive(new ConsumerRecord<>("ridex.finance.v1",0,1,payment.toString(),json.writeValueAsString(extended))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->events.enqueue("finance",payment,"PaymentInitiated","contract-correlation",
            Map.of("paymentId",payment.toString(),"password","must-not-leak"))).isInstanceOf(IllegalArgumentException.class);
    }
}
