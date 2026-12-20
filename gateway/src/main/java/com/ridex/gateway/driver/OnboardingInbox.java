package com.ridex.gateway.driver;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OnboardingInbox {
    private final JdbcTemplate db;
    public OnboardingInbox(JdbcTemplate db) { this.db=db; }
    @Transactional
    public boolean consumeOnce(UUID eventId,Runnable sideEffect) {
        String product=db.execute((java.sql.Connection connection)->connection.getMetaData().getDatabaseProductName());
        if ("PostgreSQL".equals(product)) {
            if (db.update("insert into onboarding_inbox(event_id,consumed_at) values(?,?) on conflict (event_id) do nothing",eventId,OffsetDateTime.now()) == 0) return false;
        } else {
            try { db.update("insert into onboarding_inbox(event_id,consumed_at) values(?,?)",eventId,OffsetDateTime.now()); }
            catch (DuplicateKeyException ignored) { return false; }
        }
        sideEffect.run();
        return true;
    }
}
