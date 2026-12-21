package com.ridex.gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import com.ridex.gateway.driver.OnboardingEventBroker;
import com.ridex.gateway.driver.OnboardingOutboxService;
import com.ridex.gateway.driver.OnboardingOutboxPublisher;
import com.ridex.gateway.driver.AdminOnboardingController;
import org.springframework.boot.test.mock.mockito.MockBean;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_POSTGRES_URL",matches="jdbc:postgresql:.*")
@SpringBootTest(properties={"spring.datasource.url=${RIDEX_TEST_POSTGRES_URL}","spring.datasource.username=postgres","spring.datasource.driver-class-name=org.postgresql.Driver","ridex.onboarding.publisher-enabled=false"})
class PostgresMigrationTests {
    @Autowired JdbcTemplate db;
    @Autowired OnboardingOutboxService outbox;
    @Autowired OnboardingOutboxPublisher publisher;
    @Autowired AdminOnboardingController reviews;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;
    @Autowired com.ridex.gateway.driver.OnboardingInbox inbox;
    @MockBean OnboardingEventBroker broker;
    @org.junit.jupiter.api.BeforeEach void clearOutbox(){db.update("delete from onboarding_outbox");}
    @Test void flywayMigrationsApplyToPostgres() {
        assertThat(db.queryForObject("select count(*) from flyway_schema_history where success=true",Integer.class)).isGreaterThanOrEqualTo(12);
        assertThat(db.queryForObject("select count(*) from information_schema.tables where table_name='onboarding_outbox'",Integer.class)).isEqualTo(1);
    }
    @Test void concurrentPublisherWorkersClaimOnce() throws Exception {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","pg-concurrency","{}");
        var pool=Executors.newFixedThreadPool(2);
        try {
            var one=pool.submit(()->publisher.publishNext());
            var two=pool.submit(()->publisher.publishNext());
            one.get(10,TimeUnit.SECONDS);
            two.get(10,TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        verify(broker,times(1)).publish(eq(event),anyString(),anyString(),anyString());
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
    }
    @Test void concurrentDocumentApprovalHasOneAuditAndEvent() throws Exception {
        UUID driver=UUID.randomUUID(),user=UUID.randomUUID(),document=UUID.randomUUID(),admin=UUID.randomUUID();
        var now=java.time.OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Concurrency","UNDER_REVIEW",now,now);
        db.update("insert into driver_documents(id,driver_id,document_type,storage_key,mime_type,file_size,expiry_date,status,submitted_at) values(?,?,?,?,?,?,?,?,?)",document,driver,"DRIVING_LICENSE","private/concurrency","application/pdf",100,java.time.LocalDate.now().plusDays(1),"SUBMITTED",now);
        var principal=new org.springframework.security.core.userdetails.User(admin.toString(),"",java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")));
        var pool=Executors.newFixedThreadPool(2);
        try {
            var one=pool.submit(()->{try{reviews.approveDocument(document,principal,0);}catch(Exception ignored){}});
            var two=pool.submit(()->{try{reviews.approveDocument(document,principal,0);}catch(Exception ignored){}});
            one.get(10,TimeUnit.SECONDS);two.get(10,TimeUnit.SECONDS);
        } finally {pool.shutdownNow();}
        assertThat(db.queryForObject("select status from driver_documents where id=?",String.class,document)).isEqualTo("APPROVED");
        assertThat(db.queryForObject("select count(*) from onboarding_audit_events where document_id=? and action='DOCUMENT_APPROVED'",Integer.class,document)).isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=? and event_type='DriverDocumentApproved'",Integer.class,driver)).isEqualTo(1);
    }
    @Test void rolledBackOutboxMutationIsNotPublished() {
        UUID event=transactions.execute(status->{UUID id=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","rollback","{}");status.setRollbackOnly();return id;});
        assertThat(db.queryForObject("select count(*) from onboarding_outbox where event_id=?",Integer.class,event)).isZero();
    }
    @Test void expiredClaimIsRecoveredAfterWorkerRestart() {
        UUID event=outbox.enqueue(UUID.randomUUID(),"Driver","DriverRegistered","ridex.driver.v1","restart","{}");
        db.update("update onboarding_outbox set claim_owner=?,claimed_until=? where event_id=?",UUID.randomUUID(),java.time.OffsetDateTime.now().minusMinutes(1),event);
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from onboarding_outbox where event_id=?",String.class,event)).isEqualTo("PUBLISHED");
    }
    @Test void concurrentDuplicateDeliveryHasOnePersistentEffect() throws Exception {
        UUID event=UUID.randomUUID();var effects=new java.util.concurrent.atomic.AtomicInteger();var pool=Executors.newFixedThreadPool(2);
        try {
            var one=pool.submit(()->inbox.consumeOnce(event,effects::incrementAndGet));
            var two=pool.submit(()->inbox.consumeOnce(event,effects::incrementAndGet));
            assertThat(java.util.List.of(one.get(10,TimeUnit.SECONDS),two.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        } finally {pool.shutdownNow();}
        assertThat(effects.get()).isEqualTo(1);
        assertThat(inbox.consumeOnce(event,effects::incrementAndGet)).isFalse();
        assertThat(db.queryForObject("select count(*) from onboarding_inbox where event_id=?",Integer.class,event)).isEqualTo(1);
    }
}
