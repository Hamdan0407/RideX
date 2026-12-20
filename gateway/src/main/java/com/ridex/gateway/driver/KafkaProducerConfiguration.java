package com.ridex.gateway.driver;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.ProducerListener;

@Configuration
class KafkaProducerConfiguration {
    private static final Logger log=LoggerFactory.getLogger(KafkaProducerConfiguration.class);

    @Bean
    KafkaTemplate<String,String> kafkaTemplate(ProducerFactory<String,String> factory) {
        var template=new KafkaTemplate<String,String>(factory);
        template.setProducerListener(new ProducerListener<>() {
            @Override public void onError(ProducerRecord<String,String> record,RecordMetadata metadata,Exception failure) {
                log.warn("Kafka delivery failed topic={} cause={}",record.topic(),failure.getClass().getSimpleName());
            }
        });
        return template;
    }
}
