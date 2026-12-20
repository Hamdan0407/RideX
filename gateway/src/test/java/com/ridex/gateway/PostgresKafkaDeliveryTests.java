package com.ridex.gateway;

import com.ridex.gateway.driver.OnboardingOutboxPublisher;
import com.ridex.gateway.driver.OnboardingOutboxService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_POSTGRES_URL",matches="jdbc:postgresql:.*")
@EmbeddedKafka(partitions=1,topics={"ridex.driver.v1","ridex.driver.v1.dlq.v1"})
@SpringBootTest(properties={"spring.datasource.url=${RIDEX_TEST_POSTGRES_URL}","spring.datasource.username=postgres","spring.datasource.driver-class-name=org.postgresql.Driver","spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}","spring.kafka.consumer.auto-offset-reset=earliest","ridex.onboarding.publisher-enabled=false","ridex.onboarding.consumer-enabled=true","ridex.onboarding.consumer-group=release3-test-consumer"})
class PostgresKafkaDeliveryTests {
 @Autowired OnboardingOutboxService outbox; @Autowired OnboardingOutboxPublisher publisher; @Autowired JdbcTemplate db;
 @Autowired KafkaTemplate<String,String> kafka; @Autowired EmbeddedKafkaBroker broker;
 @Autowired org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners;
 @Autowired com.ridex.gateway.driver.DriverService drivers;
 @Autowired org.springframework.transaction.support.TransactionTemplate transactions;
 @Autowired io.micrometer.core.instrument.MeterRegistry meters;
 @org.junit.jupiter.api.BeforeEach void clearOutbox(){db.update("delete from onboarding_outbox");}
 String registered(UUID driver){return "{\"driverId\":\""+driver+"\",\"userId\":\""+UUID.randomUUID()+"\"}";}
 @Test void postgresCommitPrecedesKafkaAckAndPublishedMarker() {
  UUID driver=UUID.randomUUID(),event=outbox.enqueue(driver,"Driver","DriverRegistered","ridex.driver.v1","pg-kafka",registered(driver));
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
  assertThat(publisher.publishNext()).isTrue();
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
 }
 @Test void applicationListenerPersistsOneEffectForKafkaRedelivery() throws Exception {
  UUID aggregate=UUID.randomUUID();UUID event=outbox.enqueue(aggregate,"Driver","DriverRegistered","ridex.driver.v1","consumer-correlation",registered(aggregate));
  for(int i=0;i<20 && !"PUBLISHED".equals(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event));i++)publisher.publishNext();
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
  String payload=db.queryForObject("select payload from onboarding_outbox where event_id=?",String.class,event);
  kafka.send("ridex.driver.v1",aggregate.toString(),payload).get();
  for(int i=0;i<60 && db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
  assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)).isEqualTo(1);
  assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
  assertThat(db.queryForObject("select correlation_id from onboarding_event_receipts where event_id=?",String.class,event)).isEqualTo("consumer-correlation");
 }
 @Test void poisonEventIsRetriedAndSentToDeadLetterTopic() throws Exception {
  String poison="not-json-"+UUID.randomUUID();kafka.send("ridex.driver.v1",UUID.randomUUID().toString(),poison).get();
  var props=new java.util.HashMap<String,Object>();
  props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,broker.getBrokersAsString());
  props.put(ConsumerConfig.GROUP_ID_CONFIG,"release3-dlt-"+UUID.randomUUID());
  props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");
  props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
  props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
  try(var consumer=new DefaultKafkaConsumerFactory<String,String>(props).createConsumer()) {
   consumer.subscribe(java.util.List.of("ridex.driver.v1.dlq.v1"));boolean found=false;
   for(int i=0;i<20 && !found;i++)for(var record:consumer.poll(Duration.ofSeconds(1)))if(poison.equals(record.value()))found=true;
   assertThat(found).isTrue();
  }
 }
 @Test void listenerRestartConsumesCommittedEventWithoutLosingIt() throws Exception {
  var container=listeners.getListenerContainers().iterator().next();
  container.stop();
  UUID aggregate=UUID.randomUUID(),event=outbox.enqueue(aggregate,"Driver","DriverRegistered","ridex.driver.v1","restart-correlation",registered(aggregate));
  String payload=db.queryForObject("select payload from onboarding_outbox where event_id=?",String.class,event);
  kafka.send("ridex.driver.v1",aggregate.toString(),payload).get();
  assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isZero();
  container.start();
  for(int i=0;i<60 && db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
  assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
 }
 @Test void realKafkaFailureAfterBusinessCommitRetriesAndRecovers() throws Exception {
  UUID user=UUID.randomUUID();var driver=drivers.apply(user,new com.ridex.gateway.driver.DriverModels.ApplicationRequest("Broker Failure"),"failure-recovery");
  UUID event=db.queryForObject("select event_id from onboarding_outbox where aggregate_id=? and event_type='DriverRegistered'",UUID.class,driver.id());
  assertThat(db.queryForObject("select count(*) from drivers where id=?",Integer.class,driver.id())).isEqualTo(1);
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
  var config=new java.util.HashMap<String,Object>();
  config.put(org.apache.kafka.clients.producer.ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,"127.0.0.1:1");
  config.put(org.apache.kafka.clients.producer.ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,org.apache.kafka.common.serialization.StringSerializer.class);
  config.put(org.apache.kafka.clients.producer.ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,org.apache.kafka.common.serialization.StringSerializer.class);
  config.put(org.apache.kafka.clients.producer.ProducerConfig.MAX_BLOCK_MS_CONFIG,1000);
  config.put(org.apache.kafka.clients.producer.ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,1000);
  config.put(org.apache.kafka.clients.producer.ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,1200);
  var unavailable=new KafkaTemplate<String,String>(new org.springframework.kafka.core.DefaultKafkaProducerFactory<>(config));
  unavailable.setProducerListener(new org.springframework.kafka.support.ProducerListener<>() {
   @Override public void onError(org.apache.kafka.clients.producer.ProducerRecord<String,String> record,
       org.apache.kafka.clients.producer.RecordMetadata metadata,Exception failure) { }
  });
  try {
   var failing=new OnboardingOutboxPublisher(db,transactions,new com.ridex.gateway.driver.KafkaOnboardingBroker(unavailable),meters);
   for(int i=0;i<20 && db.queryForObject("select retry_count from onboarding_outbox where event_id=?",Integer.class,event)==0;i++)failing.publishNext();
  } finally {unavailable.destroy();}
  assertThat(db.queryForObject("select retry_count from onboarding_outbox where event_id=?",Integer.class,event)).isEqualTo(1);
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
  assertThat(db.queryForObject("select count(*) from drivers where id=?",Integer.class,driver.id())).isEqualTo(1);
  db.update("update onboarding_outbox set next_attempt_at=? where event_id=?",java.time.OffsetDateTime.now().minusSeconds(1),event);
  for(int i=0;i<20 && !"PUBLISHED".equals(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event));i++)publisher.publishNext();
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
  for(int i=0;i<60 && db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
  assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
 }
 @Test void crashAfterBrokerAckBeforeStatusUpdateRedeliversWithoutDuplicateEffect() throws Exception {
  UUID aggregate=UUID.randomUUID(),event=outbox.enqueue(aggregate,"Driver","DriverRegistered","ridex.driver.v1","crash-after-ack",registered(aggregate));
  String payload=db.queryForObject("select payload from onboarding_outbox where event_id=?",String.class,event);
  kafka.send("ridex.driver.v1",aggregate.toString(),payload).get();
  for(int i=0;i<60 && db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
  assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
  for(int i=0;i<20 && !"PUBLISHED".equals(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event));i++)publisher.publishNext();
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
  Thread.sleep(300);
  assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)).isEqualTo(1);
 }
 @Test void postgresOutboxMarksExhaustedBrokerFailurePermanentlyFailed() {
  UUID driver=UUID.randomUUID(),event=outbox.enqueue(driver,"Driver","DriverRegistered","ridex.driver.v1","exhausted",registered(driver));
  db.update("update onboarding_outbox set retry_count=4 where event_id=?",event);
  var config=new java.util.HashMap<String,Object>();
  config.put(org.apache.kafka.clients.producer.ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,"127.0.0.1:1");
  config.put(org.apache.kafka.clients.producer.ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,org.apache.kafka.common.serialization.StringSerializer.class);
  config.put(org.apache.kafka.clients.producer.ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,org.apache.kafka.common.serialization.StringSerializer.class);
  config.put(org.apache.kafka.clients.producer.ProducerConfig.MAX_BLOCK_MS_CONFIG,1000);
  var unavailable=new KafkaTemplate<String,String>(new org.springframework.kafka.core.DefaultKafkaProducerFactory<>(config));
  unavailable.setProducerListener(new org.springframework.kafka.support.ProducerListener<>() {
   @Override public void onError(org.apache.kafka.clients.producer.ProducerRecord<String,String> record,
       org.apache.kafka.clients.producer.RecordMetadata metadata,Exception failure) { }
  });
  try {
   var failing=new OnboardingOutboxPublisher(db,transactions,new com.ridex.gateway.driver.KafkaOnboardingBroker(unavailable),meters);
   for(int i=0;i<20 && !"FAILED".equals(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event));i++)failing.publishNext();
  } finally {unavailable.destroy();}
  assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("FAILED");
  assertThat(db.queryForObject("select retry_count from onboarding_outbox where event_id=?",Integer.class,event)).isEqualTo(5);
  assertThat(db.queryForObject("select published_at from onboarding_outbox where event_id=?",Object.class,event)).isNull();
 }
}
