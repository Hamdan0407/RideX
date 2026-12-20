package com.ridex.gateway.driver;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="ridex.onboarding.expiry-job-enabled",havingValue="true",matchIfMissing=true)
public class OnboardingExpiryJob {
    private final JdbcTemplate db; private final DriverStatusService statuses;
    public OnboardingExpiryJob(JdbcTemplate db,DriverStatusService statuses){this.db=db;this.statuses=statuses;}
    @Scheduled(fixedDelayString="${ridex.onboarding.expiry-check-ms:3600000}")
    public void validate(){for(UUID id:db.queryForList("select id from drivers where status='APPROVED'",UUID.class))statuses.recalculate(id,"expiry-check");}
}
