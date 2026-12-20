package com.ridex.gateway;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ServiceBoundaryTests {
    private final Path root=Path.of("src","main","java","com","ridex","gateway");
    private final Path migrations=Path.of("src","main","resources","db","migration");

    private void noTableReference(Path directory,String... tables) throws Exception {
        try(var files=Files.walk(directory)) {
            for(Path file:files.filter(p->p.toString().endsWith(".java")).toList()) {
                String source=Files.readString(file).toLowerCase();
                for(String table:tables)
                    assertThat(Pattern.compile("\\b(from|join|into|update|table|references)\\s+"+table+"\\b").matcher(source).find())
                        .as(file+" must not query or migrate "+table).isFalse();
            }
        }
    }
    @Test void identityAndDriverUseOnlyTheirOwnedTables() throws Exception {
        noTableReference(root.resolve("identity"),"drivers","vehicles","driver_documents","onboarding_outbox",
            "onboarding_inbox","onboarding_event_receipts","onboarding_audit_events",
            "onboarding_command_idempotency","onboarding_api_rate_limits");
        noTableReference(root.resolve("driver"),"users","refresh_tokens","audit_events");
        noTableReference(root.resolve("common"),"users","refresh_tokens","drivers","vehicles","driver_documents");
        noTableReference(root.resolve("health"),"users","refresh_tokens","drivers","vehicles","driver_documents");
    }
    @Test void migrationsAndIdentityReferenceRespectLogicalOwnership() throws Exception {
        String identity=Files.readString(migrations.resolve("V1__identity_onboarding.sql")).toLowerCase();
        assertThat(identity).doesNotContain("create table drivers","create table vehicles","create table driver_documents");
        try(var files=Files.list(migrations)) {
            for(Path migration:files.filter(p->p.getFileName().toString().matches("V[2-9].*\\.sql")).toList()) {
                String source=Files.readString(migration).toLowerCase();
                assertThat(source).doesNotContain("references users","from users","join users","create table users");
            }
        }
        String driver=Files.readString(root.resolve("driver").resolve("DriverService.java"));
        assertThat(driver).contains("user_id").doesNotContain("join users");
    }
    @Test void release4ModulesDoNotQueryOtherDomainTables() throws Exception {
        noTableReference(root.resolve("ride"),"users","refresh_tokens","drivers","vehicles","driver_documents",
            "onboarding_outbox","onboarding_inbox","onboarding_audit_events");
        String pricing=Files.readString(root.resolve("ride").resolve("PricingService.java"))
            +Files.readString(root.resolve("ride").resolve("PricingConfiguration.java"));
        assertThat(pricing.toLowerCase()).doesNotContain("from rides","join rides","update rides","into rides");
        String migration=Files.readString(migrations.resolve("V9__pricing_ride_core.sql")).toLowerCase();
        assertThat(migration).doesNotContain("references users","references drivers","references fare_estimates");
    }
}
