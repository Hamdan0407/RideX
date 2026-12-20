package com.ridex.gateway;

import com.ridex.gateway.ride.*;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
class Release4OutboxReliabilityTests {
    @Autowired JdbcTemplate db;@Autowired RideOutboxService outbox;@Autowired RideOutboxPublisher publisher;
    @Autowired TransactionTemplate transactions;
    @MockBean RideEventBroker broker;
    @BeforeEach void clear(){db.update("delete from ride_outbox");reset(broker);}
    UUID event(){UUID id=UUID.randomUUID();return outbox.enqueue(id,"RideRequested","outbox-test",id.toString(),Map.of("rideId",id.toString(),"status","REQUESTED"));}
    @Test void rollbackLeavesNoEvent(){
        UUID id=transactions.execute(status->{UUID event=event();status.setRollbackOnly();return event;});
        assertThat(db.queryForObject("select count(*) from ride_outbox where event_id=?",Integer.class,id)).isZero();
        assertThat(publisher.publishNext()).isFalse();
    }
    @Test void ackIsRequiredAndRetryEventuallyPublishes()throws Exception{
        UUID id=event();
        doThrow(new RuntimeException("broker unavailable")).doNothing().when(broker).publish(eq(id),anyString(),anyString(),anyString());
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,id)).isEqualTo("PENDING");
        assertThat(db.queryForObject("select retry_count from ride_outbox where event_id=?",Integer.class,id)).isEqualTo(1);
        db.update("update ride_outbox set next_attempt_at=? where event_id=?",OffsetDateTime.now().minusSeconds(1),id);
        assertThat(publisher.publishNext()).isTrue();
        verify(broker,times(2)).publish(eq(id),anyString(),anyString(),anyString());
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,id)).isEqualTo("PUBLISHED");
    }
    @Test void boundedFailuresReachPermanentFailedState()throws Exception{
        UUID id=event();doThrow(new RuntimeException("broker unavailable")).when(broker).publish(eq(id),anyString(),anyString(),anyString());
        for(int i=0;i<5;i++){
            db.update("update ride_outbox set next_attempt_at=? where event_id=?",OffsetDateTime.now().minusSeconds(1),id);
            assertThat(publisher.publishNext()).isTrue();
        }
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,id)).isEqualTo("FAILED");
        assertThat(db.queryForObject("select retry_count from ride_outbox where event_id=?",Integer.class,id)).isEqualTo(5);
        assertThat(db.queryForObject("select last_error from ride_outbox where event_id=?",String.class,id)).isEqualTo("RuntimeException");
        assertThat(publisher.publishNext()).isFalse();
    }
    @Test void expiredLeaseCanBeRecoveredByAnotherWorker()throws Exception{
        UUID id=event();
        db.update("update ride_outbox set claim_owner=?,claimed_until=? where event_id=?",UUID.randomUUID(),OffsetDateTime.now().minusSeconds(1),id);
        assertThat(publisher.publishNext()).isTrue();
        assertThat(db.queryForObject("select status from ride_outbox where event_id=?",String.class,id)).isEqualTo("PUBLISHED");
    }
}
