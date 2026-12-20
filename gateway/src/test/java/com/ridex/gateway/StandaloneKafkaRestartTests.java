package com.ridex.gateway;

import com.ridex.gateway.driver.DriverModels.ApplicationRequest;
import com.ridex.gateway.driver.DriverService;
import com.ridex.gateway.driver.OnboardingOutboxPublisher;
import com.ridex.gateway.driver.OnboardingOutboxService;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named="RIDEX_STANDALONE_KAFKA_PID",matches="[0-9]+")
@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5543/postgres","spring.datasource.username=postgres",
    "spring.datasource.driver-class-name=org.postgresql.Driver","spring.kafka.bootstrap-servers=127.0.0.1:19092",
    "spring.kafka.consumer.auto-offset-reset=earliest","spring.kafka.producer.properties.max.block.ms=2000",
    "spring.kafka.producer.properties.request.timeout.ms=1000","spring.kafka.producer.properties.delivery.timeout.ms=1200",
    "ridex.onboarding.publisher-enabled=false","ridex.onboarding.consumer-enabled=true",
    "ridex.onboarding.consumer-group=release3-standalone-restart-test"})
class StandaloneKafkaRestartTests {
    @Autowired DriverService drivers;
    @Autowired OnboardingOutboxPublisher publisher;
    @Autowired OnboardingOutboxService outbox;
    @Autowired JdbcTemplate db;
    @Autowired KafkaTemplate<String,String> kafka;

    private boolean reachable() {
        try(var socket=new Socket()){socket.connect(new InetSocketAddress("127.0.0.1",19092),500);return true;}
        catch(Exception ignored){return false;}
    }
    private void waitForBroker(boolean expected) throws Exception {
        for(int i=0;i<120;i++){if(reachable()==expected)return;Thread.sleep(500);}
        throw new IllegalStateException("standalone Kafka availability did not change");
    }
    @Test void committedEventRecoversAfterRealKafkaProcessRestart() throws Exception {
        assertThat(reachable()).isTrue();
        UUID driver=drivers.apply(UUID.randomUUID(),new ApplicationRequest("Kafka Restart"),"real-broker-restart").id();
        UUID event=db.queryForObject("select event_id from onboarding_outbox where aggregate_id=? and event_type='DriverRegistered'",UUID.class,driver);
        ProcessHandle original=ProcessHandle.of(Long.parseLong(System.getenv("RIDEX_STANDALONE_KAFKA_PID"))).orElseThrow();
        assertThat(original.destroy()).isTrue();
        waitForBroker(false);
        try {
            for(int i=0;i<10 && db.queryForObject("select retry_count from onboarding_outbox where event_id=?",Integer.class,event)==0;i++)publisher.publishNext();
            assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
            assertThat(db.queryForObject("select retry_count from onboarding_outbox where event_id=?",Integer.class,event)).isGreaterThan(0);
        } finally {
            Path cp=Path.of("target","test-classpath.txt").toAbsolutePath();
            Path config=Path.of("target","standalone-kafka.properties").toAbsolutePath();
            Path log=Path.of("target","standalone-kafka-restarted.log").toAbsolutePath();
            new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),"-cp",Files.readString(cp).trim(),"kafka.Kafka",config.toString())
                .directory(Path.of(".").toAbsolutePath().toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            waitForBroker(true);
        }
        assertThat(db.queryForObject("select count(*) from drivers where id=?",Integer.class,driver)).isEqualTo(1);
        db.update("update onboarding_outbox set next_attempt_at=? where event_id=?",OffsetDateTime.now().minusSeconds(1),event);
        for(int i=0;i<20 && !"PUBLISHED".equals(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event));i++){
            publisher.publishNext();Thread.sleep(250);
        }
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
        for(int i=0;i<60 && db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
        assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
        String payload=db.queryForObject("select payload from onboarding_outbox where event_id=?",String.class,event);
        kafka.send("ridex.driver.v1",driver.toString(),payload).get();
        Thread.sleep(300);
        assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)).isEqualTo(1);
    }

    @Test void everyOnboardingEventReachesDeclaredConsumerOnStandaloneKafkaAndPostgres() throws Exception {
        assertThat(reachable()).isTrue();
        for(String type:new String[]{"DriverRegistered","DriverDocumentsSubmitted","DriverDocumentApproved",
                "DriverDocumentRejected","DriverDocumentDeleted","VehicleRegistered","VehicleApproved","VehicleRejected","DriverApproved","DriverRejected"}) {
            UUID driver=UUID.randomUUID(),vehicle=UUID.randomUUID(),document=UUID.randomUUID(),user=UUID.randomUUID();
            boolean isVehicle=type.startsWith("Vehicle");
            UUID aggregate=isVehicle?vehicle:driver;
            String data;
            if(type.equals("DriverRegistered"))data="{\"driverId\":\""+driver+"\",\"userId\":\""+user+"\"}";
            else if(type.equals("DriverDocumentsSubmitted"))data="{\"driverId\":\""+driver+"\",\"documentId\":\""+document+"\",\"documentTypes\":[\"DRIVING_LICENSE\"]}";
            else if(type.startsWith("DriverDocument"))data="{\"driverId\":\""+driver+"\",\"documentId\":\""+document+"\"}";
            else if(type.equals("VehicleRegistered"))data="{\"driverId\":\""+driver+"\",\"vehicleId\":\""+vehicle+"\",\"category\":\"BIKE\"}";
            else if(isVehicle)data="{\"driverId\":\""+driver+"\",\"vehicleId\":\""+vehicle+"\"}";
            else data="{\"driverId\":\""+driver+"\"}";
            UUID event=pendingEvent(aggregate,isVehicle?"Vehicle":"Driver",type,data);
            for(int i=0;i<20 && !"PUBLISHED".equals(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event));i++){
                publisher.publishNext();Thread.sleep(100);
            }
            assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).as(type).isEqualTo("PUBLISHED");
            for(int i=0;i<100 && db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
            assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)).as(type).isEqualTo(1);
            assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).as(type).isEqualTo(1);
            String payload=db.queryForObject("select payload from onboarding_outbox where event_id=?",String.class,event);
            kafka.send("ridex.driver.v1",aggregate.toString(),payload).get();
            Thread.sleep(100);
            assertThat(db.queryForObject("select count(*) from onboarding_event_receipts where event_id=?",Integer.class,event)).as(type+" duplicate").isEqualTo(1);
        }
    }
    private UUID pendingEvent(UUID aggregate,String aggregateType,String type,String data){
        return outbox.enqueue(aggregate,aggregateType,type,"ridex.driver.v1","standalone-contract",data);
    }
}
