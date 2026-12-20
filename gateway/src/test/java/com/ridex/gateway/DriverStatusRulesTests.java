package com.ridex.gateway;

import com.ridex.gateway.driver.DriverStatusService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties="ridex.onboarding.publisher-enabled=false")
class DriverStatusRulesTests {
 @Autowired JdbcTemplate db; @Autowired DriverStatusService statuses;
 @Test void rejectedAndExpiredRequirementsBlockApprovalUntilResubmitted() {
  UUID driver=UUID.randomUUID(),user=UUID.randomUUID(),vehicle=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now();
  db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at,admin_approved) values(?,?,?,?,?,?,?)",driver,user,"Rule Test","UNDER_REVIEW",now,now,true);
  db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",vehicle,driver,"BIKE",vehicle.toString(),"APPROVED",now,now);
  for(String type:new String[]{"DRIVING_LICENSE","GOVERNMENT_ID","DRIVER_PHOTO"})add(driver,null,type,"APPROVED",LocalDate.now().plusDays(1));
  for(String type:new String[]{"VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE"})add(driver,vehicle,type,"APPROVED",LocalDate.now().plusDays(1));
  assertThat(statuses.recalculate(driver,"rules")).isEqualTo("APPROVED");
  db.update("update driver_documents set expiry_date=? where driver_id=? and document_type='DRIVING_LICENSE'",LocalDate.now().minusDays(1),driver);
  new com.ridex.gateway.driver.OnboardingExpiryJob(db,statuses).validate();
  assertThat(db.queryForObject("select status from drivers where id=?",String.class,driver)).isEqualTo("UNDER_REVIEW");
  db.update("update driver_documents set status='REJECTED' where driver_id=? and document_type='INSURANCE'",driver);
  assertThat(statuses.recalculate(driver,"rules")).isEqualTo("UNDER_REVIEW");
  add(driver,null,"DRIVING_LICENSE","APPROVED",LocalDate.now().plusDays(10));
  add(driver,vehicle,"INSURANCE","APPROVED",LocalDate.now().plusDays(10));
  assertThat(statuses.recalculate(driver,"rules")).isEqualTo("APPROVED");
  db.update("update driver_documents set expiry_date=null where driver_id=? and document_type='INSURANCE' and status='APPROVED'",driver);
  assertThat(statuses.recalculate(driver,"rules")).isEqualTo("UNDER_REVIEW");
  db.update("update driver_documents set expiry_date=? where driver_id=? and document_type='INSURANCE' and status='APPROVED'",LocalDate.now(),driver);
  assertThat(statuses.recalculate(driver,"rules")).isEqualTo("APPROVED");
  db.update("update driver_documents set expiry_date=? where driver_id=? and document_type='POLLUTION_CERTIFICATE'",LocalDate.now().minusDays(1),driver);
  assertThat(statuses.recalculate(driver,"rules")).isEqualTo("UNDER_REVIEW");
 }
 private void add(UUID driver,UUID vehicle,String type,String state,LocalDate expiry){db.update("insert into driver_documents(id,driver_id,vehicle_id,document_type,storage_key,mime_type,file_size,expiry_date,status,submitted_at) values(?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),driver,vehicle,type,"private/test","application/pdf",1024,expiry,state,OffsetDateTime.now());}
}
