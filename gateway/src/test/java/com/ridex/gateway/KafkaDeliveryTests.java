package com.ridex.gateway;

import com.ridex.gateway.driver.OnboardingInbox;
import com.ridex.gateway.driver.OnboardingOutboxPublisher;
import com.ridex.gateway.driver.OnboardingOutboxService;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import static org.assertj.core.api.Assertions.assertThat;

@EmbeddedKafka(partitions=1,topics="ridex.driver.v1")
@SpringBootTest(properties={"ridex.onboarding.publisher-enabled=false","spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}","spring.datasource.url=jdbc:h2:mem:ridex_kafka;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"})
class KafkaDeliveryTests {
    @Autowired OnboardingOutboxService outbox;
    @Autowired OnboardingOutboxPublisher publisher;
    @Autowired OnboardingInbox inbox;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired JdbcTemplate db;

    @Test void committedOutboxEventIsAcknowledgedAndConsumedOnce() throws Exception {
        UUID aggregate=UUID.randomUUID();
        UUID event=outbox.enqueue(aggregate,"Driver","DriverRegistered","ridex.driver.v1","kafka-correlation","{}");
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
        var props=new java.util.HashMap<String,Object>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,broker.getBrokersAsString());
        props.put(ConsumerConfig.GROUP_ID_CONFIG,"release3-"+UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        try(var consumer=new DefaultKafkaConsumerFactory<String,String>(props).createConsumer()) {
            consumer.subscribe(java.util.List.of("ridex.driver.v1"));
            assertThat(publisher.publishNext()).isTrue();
            assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
            boolean received=false;
            for(int i=0;i<10 && !received;i++) for(var record:consumer.poll(Duration.ofSeconds(1))) {
                if(record.value().contains(event.toString())) {
                    received=true;
                    final int[] effects={0};
                    assertThat(inbox.consumeOnce(event,()->effects[0]++)).isTrue();
                    assertThat(inbox.consumeOnce(event,()->effects[0]++)).isFalse();
                    assertThat(effects[0]).isEqualTo(1);
                }
            }
            assertThat(received).isTrue();
        }
    }
}
