package com.ridex.gateway;

import com.ridex.gateway.driver.DriverModels.ApplicationRequest;
import com.ridex.gateway.driver.DriverService;
import com.ridex.gateway.driver.OnboardingOutboxPublisher;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named="RIDEX_RESTART_PG_CTL",matches=".+")
@EmbeddedKafka(partitions=1,topics={"ridex.driver.v1","ridex.driver.v1.dlq.v1"})
@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5543/postgres","spring.datasource.username=postgres",
    "spring.datasource.driver-class-name=org.postgresql.Driver","spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
    "spring.kafka.consumer.auto-offset-reset=earliest","ridex.onboarding.publisher-enabled=false","ridex.onboarding.consumer-enabled=true",
    "ridex.onboarding.consumer-group=release3-pg-restart-test"})
class PostgresRestartTests {
    @Autowired DriverService drivers;
    @Autowired OnboardingOutboxPublisher publisher;
    @Autowired JdbcTemplate db;
    @Autowired io.micrometer.core.instrument.MeterRegistry meters;

    private void control(String action) throws Exception {
        String bin=System.getenv("RIDEX_RESTART_PG_CTL");
        Path cluster=Path.of(System.getenv("RIDEX_RESTART_PG_DATA")).toAbsolutePath().normalize();
        Path expected=Path.of("target","pg_restart_cluster").toAbsolutePath().normalize();
        if(!cluster.equals(expected))throw new IllegalStateException("unexpected test cluster path");
        var args=new java.util.ArrayList<String>();args.add(bin);args.add(action);args.add("-D");args.add(cluster.toString());
        if(action.equals("stop")){args.add("-m");args.add("immediate");}
        else {args.add("-o");args.add("-p 5543");args.add("-l");args.add(Path.of("target","pg_restart_server.log").toAbsolutePath().toString());}
        args.add("-w");
        Path outputFile=Path.of("target","pg_ctl_output.log").toAbsolutePath();
        var process=new ProcessBuilder(args).redirectErrorStream(true).redirectOutput(outputFile.toFile()).start();
        if(!process.waitFor(30,java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("test PostgreSQL "+action+" timed out");
        }
        if(process.exitValue()!=0)throw new IllegalStateException("test PostgreSQL "+action+" failed: "+java.nio.file.Files.readString(outputFile));
    }

    @Test void committedOutboxAndInboxSurviveRealPostgresRestart() throws Exception {
        UUID driver=drivers.apply(UUID.randomUUID(),new ApplicationRequest("PG Restart"),"pg-restart").id();
        UUID event=db.queryForObject("select event_id from onboarding_outbox where aggregate_id=? and event_type='DriverRegistered'",UUID.class,driver);
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
        control("stop");
        double failures=meters.counter("ridex.onboarding.outbox.database_unavailable").count();
        try {org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,()->publisher.publishNext());}
        finally {control("start");}
        assertThat(meters.counter("ridex.onboarding.outbox.database_unavailable").count()).isGreaterThan(failures);
        assertThat(db.queryForObject("select count(*) from drivers where id=?",Integer.class,driver)).isEqualTo(1);
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PENDING");
        for(int i=0;i<20 && !"PUBLISHED".equals(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event));i++)publisher.publishNext();
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
        for(int i=0;i<60 && db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)==0;i++)Thread.sleep(100);
        assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from flyway_schema_history where success=true",Integer.class)).isGreaterThanOrEqualTo(12);
    }
}
