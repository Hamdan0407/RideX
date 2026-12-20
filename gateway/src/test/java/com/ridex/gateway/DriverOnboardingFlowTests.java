package com.ridex.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.identity.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties="ridex.onboarding.outbox-poll-ms=3600000")
@AutoConfigureMockMvc
class DriverOnboardingFlowTests {
 @Autowired MockMvc mvc; @Autowired JwtService jwt; @Autowired ObjectMapper json; @Autowired JdbcTemplate db;
 String token(UUID id,String role){return "Bearer "+jwt.issue(id,role);}
 JsonNode parse(String value)throws Exception{return json.readTree(value);}
 String versionFor(String path){
  String[] segments=path.split("/");
  String type=segments[4],id=segments[5];
  String table=switch(type){case "documents"->"driver_documents";case "vehicles"->"vehicles";case "drivers"->"drivers";default->throw new IllegalArgumentException(path);};
  return String.valueOf(db.queryForObject("select version from "+table+" where id=?",Long.class,UUID.fromString(id)));
 }
 void assertEventContracts(UUID driver,String... expected)throws Exception{
  var payloads=db.queryForList("select payload from onboarding_outbox where payload like ?",String.class,"%"+driver+"%");
  for(String type:expected){
   JsonNode event=null;
   for(String payload:payloads){JsonNode candidate=parse(payload);if(type.equals(candidate.path("eventType").asText())){event=candidate;break;}}
   assertThat(event).as(type).isNotNull();
   assertThat(event.path("eventVersion").asText()).isEqualTo("1");
   assertThat(event.path("topic").asText()).isEqualTo("ridex.driver.v1");
   assertThat(event.path("producer").asText()).isEqualTo("driver-service");
   assertThat(event.path("signature").asText()).matches("[0-9a-f]{64}");
   assertThat(event.path("consumers").isArray()).isTrue();
   assertThat(event.path("consumers").size()).isEqualTo(1);
   assertThat(event.path("consumers").get(0).asText()).isEqualTo("driver-audit-projection");
   assertThat(event.path("correlationId").asText()).isNotBlank();assertThat(event.path("causationId").asText()).isNotBlank();
   UUID.fromString(event.path("eventId").asText());UUID.fromString(event.path("aggregateId").asText());
   java.time.OffsetDateTime.parse(event.path("occurredAt").asText());
   assertThat(event.path("partitionKey").asText()).isEqualTo(event.path("aggregateId").asText());
   assertThat(event.path("data").path("driverId").asText()).isEqualTo(driver.toString());
   assertThat(event.toString()).doesNotContain("storageKey","password","private/","legalName");
  }
 }
 @Test void driverApprovalRequiresDriverAndVehicleDocuments()throws Exception{
  UUID user=UUID.randomUUID(),admin=UUID.randomUUID();String driverToken=token(user,"PASSENGER"),adminToken=token(admin,"ADMIN");
  String application=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content("{\"legalName\":\"Test Applicant\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID driverId=UUID.fromString(parse(application).get("id").asText());
  mvc.perform(post("/api/v1/admin/drivers/"+driverId+"/approve").header("If-Match",versionFor("/api/v1/admin/drivers/"+driverId+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isConflict());
  String vehicle=mvc.perform(post("/api/v1/drivers/me/vehicles").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
      .content("{\"category\":\"BIKE\",\"registrationNumber\":\"TN-"+driverId+"\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID vehicleId=UUID.fromString(parse(vehicle).get("id").asText());
  assertThat(parse(mvc.perform(get("/api/v1/drivers/me/vehicles/"+vehicleId).header("Authorization",driverToken))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("id").asText()).isEqualTo(vehicleId.toString());
  mvc.perform(get("/api/v1/drivers/me/vehicles/"+vehicleId).header("Authorization",token(UUID.randomUUID(),"PASSENGER"))).andExpect(status().isNotFound());
  mvc.perform(post("/api/v1/drivers/me/vehicles/"+vehicleId+"/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",token(UUID.randomUUID(),"PASSENGER")).contentType("application/json")
      .content("{\"documentType\":\"INSURANCE\",\"storageKey\":\"private/other\",\"mimeType\":\"application/pdf\",\"fileSize\":1024,\"expiryDate\":\"2099-01-01\"}"))
      .andExpect(status().isNotFound());
  mvc.perform(post("/api/v1/drivers/me/vehicles/"+vehicleId+"/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
      .content("{\"documentType\":\"INSURANCE\",\"storageKey\":\"../escape\",\"mimeType\":\"application/pdf\",\"fileSize\":1024,\"expiryDate\":\"2099-01-01\"}"))
      .andExpect(status().isBadRequest());
  mvc.perform(post("/api/v1/admin/vehicles/"+vehicleId+"/approve").header("If-Match",versionFor("/api/v1/admin/vehicles/"+vehicleId+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isConflict());
  for(String type:new String[]{"DRIVING_LICENSE","GOVERNMENT_ID","DRIVER_PHOTO"}){
   mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
       .content("{\"documentType\":\""+type+"\",\"storageKey\":\"private/"+UUID.randomUUID()+"\",\"mimeType\":\"application/pdf\",\"fileSize\":1024,\"expiryDate\":\"2099-01-01\"}"))
       .andExpect(status().isOk());
  }
  for(String type:new String[]{"VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE"}){
   mvc.perform(post("/api/v1/drivers/me/vehicles/"+vehicleId+"/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
       .content("{\"documentType\":\""+type+"\",\"storageKey\":\"private/"+UUID.randomUUID()+"\",\"mimeType\":\"application/pdf\",\"fileSize\":1024,\"expiryDate\":\"2099-01-01\"}"))
       .andExpect(status().isOk());
  }
  var docs=db.queryForList("select id from driver_documents where driver_id=?",UUID.class,driverId);
  assertThat(docs).hasSize(6);
  String publicDocs=mvc.perform(get("/api/v1/drivers/me/documents").header("Authorization",driverToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertThat(publicDocs).doesNotContain("storage_key","private/");
  for(UUID doc:docs)mvc.perform(post("/api/v1/admin/documents/"+doc+"/approve").header("If-Match",versionFor("/api/v1/admin/documents/"+doc+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isOk());
  UUID repeat=docs.get(0);
  int before=db.queryForObject("select count(*) from onboarding_audit_events where document_id=?",Integer.class,repeat);
  mvc.perform(post("/api/v1/admin/documents/"+repeat+"/approve").header("If-Match",versionFor("/api/v1/admin/documents/"+repeat+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isOk());
  assertThat(db.queryForObject("select count(*) from onboarding_audit_events where document_id=?",Integer.class,repeat)).isEqualTo(before);
  mvc.perform(post("/api/v1/admin/vehicles/"+vehicleId+"/approve").header("If-Match",versionFor("/api/v1/admin/vehicles/"+vehicleId+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isOk());
  mvc.perform(post("/api/v1/admin/vehicles/"+vehicleId+"/approve").header("If-Match",versionFor("/api/v1/admin/vehicles/"+vehicleId+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isOk());
  mvc.perform(post("/api/v1/admin/drivers/"+driverId+"/approve").header("If-Match",versionFor("/api/v1/admin/drivers/"+driverId+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isOk());
  assertThat(db.queryForObject("select status from drivers where id=?",String.class,driverId)).isEqualTo("APPROVED");
  assertThat(parse(mvc.perform(get("/api/v1/drivers/me").header("Authorization",driverToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("id").asText()).isEqualTo(driverId.toString());
  assertThat(parse(mvc.perform(get("/api/v1/drivers/me/status").header("Authorization",driverToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("status").asText()).isEqualTo("APPROVED");
  assertThat(parse(mvc.perform(get("/api/v1/drivers/me/vehicles").header("Authorization",driverToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isArray()).isTrue();
  assertThat(parse(mvc.perform(get("/api/v1/admin/drivers?status=APPROVED&page=0&size=1").header("Authorization",adminToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items").isArray()).isTrue();
  assertThat(parse(mvc.perform(get("/api/v1/admin/drivers/"+driverId).header("Authorization",adminToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("status").asText()).isEqualTo("APPROVED");
  assertThat(parse(mvc.perform(get("/api/v1/admin/drivers/"+driverId+"/documents").header("Authorization",adminToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).size()).isEqualTo(6);
  assertThat(parse(mvc.perform(get("/api/v1/admin/documents/"+docs.get(0)).header("Authorization",adminToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("status").asText()).isEqualTo("APPROVED");
  assertThat(parse(mvc.perform(get("/api/v1/admin/vehicles?status=APPROVED").header("Authorization",adminToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items").isArray()).isTrue();
  assertThat(parse(mvc.perform(get("/api/v1/admin/vehicles/"+vehicleId).header("Authorization",adminToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("status").asText()).isEqualTo("APPROVED");
  String supportToken=token(UUID.randomUUID(),"SUPPORT_AGENT");
  assertThat(parse(mvc.perform(get("/api/v1/support/drivers/"+driverId).header("Authorization",supportToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("status").asText()).isEqualTo("APPROVED");
  assertThat(parse(mvc.perform(get("/api/v1/support/drivers/"+driverId+"/documents").header("Authorization",supportToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).size()).isEqualTo(6);
  assertThat(parse(mvc.perform(get("/api/v1/support/drivers/"+driverId+"/timeline").header("Authorization",supportToken)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isArray()).isTrue();
  assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=?",Integer.class,driverId)).isGreaterThan(0);
  assertEventContracts(driverId,"DriverRegistered","DriverDocumentsSubmitted","DriverDocumentApproved","VehicleRegistered","VehicleApproved","DriverApproved");
  mvc.perform(post("/api/v1/admin/documents/"+repeat+"/reject").header("If-Match",versionFor("/api/v1/admin/documents/"+repeat+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"invalid\"}"))
      .andExpect(status().isConflict());
  UUID insurance=db.queryForObject("select id from driver_documents where driver_id=? and document_type='INSURANCE' order by submitted_at limit 1",UUID.class,driverId);
  mvc.perform(post("/api/v1/admin/documents/"+insurance+"/reject").header("If-Match",versionFor("/api/v1/admin/documents/"+insurance+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"unreadable\"}"))
      .andExpect(status().isConflict());
  mvc.perform(delete("/api/v1/drivers/me/documents/"+insurance).header("Idempotency-Key",UUID.randomUUID().toString()).header("Authorization",driverToken))
      .andExpect(status().isOk());
  assertThat(db.queryForObject("select status from drivers where id=?",String.class,driverId)).isEqualTo("UNDER_REVIEW");
  assertThat(db.queryForObject("select admin_approved from drivers where id=?",Boolean.class,driverId)).isFalse();
  assertEventContracts(driverId,"DriverDocumentDeleted","DriverRejected");
 }
 @Test void rejectionRequiresReasonAndResubmissionCanBeApproved()throws Exception{
  UUID user=UUID.randomUUID(),admin=UUID.randomUUID();String driverToken=token(user,"PASSENGER"),adminToken=token(admin,"ADMIN");
  String application=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content("{\"legalName\":\"Rejection Test\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID driverId=UUID.fromString(parse(application).get("id").asText());
  String body="{\"documentType\":\"DRIVING_LICENSE\",\"storageKey\":\"private/"+UUID.randomUUID()+"\",\"mimeType\":\"application/pdf\",\"fileSize\":1024,\"expiryDate\":\"2099-01-01\"}";
  mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content(body)).andExpect(status().isOk());
  UUID first=db.queryForObject("select id from driver_documents where driver_id=?",UUID.class,driverId);
  mvc.perform(post("/api/v1/admin/documents/"+first+"/reject").header("If-Match",versionFor("/api/v1/admin/documents/"+first+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"\"}"))
      .andExpect(status().isBadRequest());
  mvc.perform(post("/api/v1/admin/documents/"+first+"/reject").header("If-Match",versionFor("/api/v1/admin/documents/"+first+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"unreadable\"}"))
      .andExpect(status().isOk());
  mvc.perform(post("/api/v1/admin/documents/"+first+"/reject").header("If-Match",versionFor("/api/v1/admin/documents/"+first+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"unreadable\"}"))
      .andExpect(status().isOk());
  mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
      .content(body.replace("private/","private/retry-"))).andExpect(status().isOk());
  UUID second=db.queryForObject("select id from driver_documents where driver_id=? and status='SUBMITTED'",UUID.class,driverId);
  mvc.perform(post("/api/v1/admin/documents/"+second+"/approve").header("If-Match",versionFor("/api/v1/admin/documents/"+second+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isOk());
  assertThat(db.queryForObject("select status from driver_documents where id=?",String.class,second)).isEqualTo("APPROVED");
  assertEventContracts(driverId,"DriverDocumentRejected");
 }
 @Test void expiredDocumentsCannotBeApproved()throws Exception{
  UUID user=UUID.randomUUID(),admin=UUID.randomUUID();String driverToken=token(user,"PASSENGER"),adminToken=token(admin,"ADMIN");
  String application=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content("{\"legalName\":\"Expired Test\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID driverId=UUID.fromString(parse(application).get("id").asText());
  String document="{\"documentType\":\"DRIVING_LICENSE\",\"storageKey\":\"private/"+UUID.randomUUID()+"\",\"mimeType\":\"application/pdf\",\"fileSize\":1024,\"expiryDate\":\"2020-01-01\"}";
  mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content(document)).andExpect(status().isOk());
  UUID doc=db.queryForObject("select id from driver_documents where driver_id=?",UUID.class,driverId);
  mvc.perform(post("/api/v1/admin/documents/"+doc+"/approve").header("If-Match",versionFor("/api/v1/admin/documents/"+doc+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isConflict());
  assertThat(db.queryForObject("select status from driver_documents where id=?",String.class,doc)).isEqualTo("SUBMITTED");
 }
 @Test void requiredExpiryMustBePresentAndTodayIsStillValid() throws Exception {
  UUID user=UUID.randomUUID(),admin=UUID.randomUUID();String driverToken=token(user,"PASSENGER"),adminToken=token(admin,"ADMIN");
  String application=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content("{\"legalName\":\"Expiry Boundary\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID driver=UUID.fromString(parse(application).get("id").asText());
  String base="{\"documentType\":\"DRIVING_LICENSE\",\"storageKey\":\"private/"+UUID.randomUUID()+"\",\"mimeType\":\"application/pdf\",\"fileSize\":1024";
  mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content(base+"}"))
      .andExpect(status().isBadRequest());
  mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
      .content(base+",\"expiryDate\":\""+java.time.LocalDate.now()+"\"}"))
      .andExpect(status().isOk());
  UUID doc=db.queryForObject("select id from driver_documents where driver_id=?",UUID.class,driver);
  mvc.perform(post("/api/v1/admin/documents/"+doc+"/approve").header("If-Match",versionFor("/api/v1/admin/documents/"+doc+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isOk());
 }
 @Test void rejectedVehicleCanBeResubmittedButExpiredVehicleDocumentBlocksApproval()throws Exception{
  UUID user=UUID.randomUUID(),admin=UUID.randomUUID();String driverToken=token(user,"PASSENGER"),adminToken=token(admin,"ADMIN");
  String application=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content("{\"legalName\":\"Vehicle Resubmission\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID driver=UUID.fromString(parse(application).get("id").asText());
  String registration="TN-"+driver;
  String request="{\"category\":\"BIKE\",\"registrationNumber\":\""+registration+"\"}";
  String vehicle=mvc.perform(post("/api/v1/drivers/me/vehicles").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content(request))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID id=UUID.fromString(parse(vehicle).get("id").asText());
  mvc.perform(post("/api/v1/admin/vehicles/"+id+"/reject").header("If-Match",versionFor("/api/v1/admin/vehicles/"+id+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"inspection failed\"}"))
      .andExpect(status().isOk());
  mvc.perform(post("/api/v1/admin/vehicles/"+id+"/reject").header("If-Match",versionFor("/api/v1/admin/vehicles/"+id+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"inspection failed\"}"))
      .andExpect(status().isOk());
  assertThat(db.queryForObject("select count(*) from onboarding_audit_events where vehicle_id=? and action='VEHICLE_REJECTED'",Integer.class,id)).isEqualTo(1);
  assertEventContracts(driver,"VehicleRejected");
  mvc.perform(put("/api/v1/drivers/me/vehicles/"+id).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",token(UUID.randomUUID(),"PASSENGER")).contentType("application/json").content(request))
      .andExpect(status().isNotFound());
  mvc.perform(put("/api/v1/drivers/me/vehicles/"+id).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content(request))
      .andExpect(status().isOk());
  mvc.perform(post("/api/v1/admin/vehicles/"+id+"/approve").header("If-Match",versionFor("/api/v1/admin/vehicles/"+id+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isConflict());
  for(String type:new String[]{"VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE"}){
   String expiry=type.equals("INSURANCE")?",\"expiryDate\":\"2020-01-01\"":type.equals("POLLUTION_CERTIFICATE")?",\"expiryDate\":\"2099-01-01\"":"";
   mvc.perform(post("/api/v1/drivers/me/vehicles/"+id+"/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
       .content("{\"documentType\":\""+type+"\",\"storageKey\":\"private/"+UUID.randomUUID()+"\",\"mimeType\":\"application/pdf\",\"fileSize\":1024"+expiry+"}"))
       .andExpect(status().isOk());
  }
  var documents=db.queryForList("select id from driver_documents where vehicle_id=?",UUID.class,id);
  for(UUID document:documents){
   var result=mvc.perform(post("/api/v1/admin/documents/"+document+"/approve").header("If-Match",versionFor("/api/v1/admin/documents/"+document+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken));
   if(db.queryForObject("select document_type from driver_documents where id=?",String.class,document).equals("INSURANCE"))result.andExpect(status().isConflict());
   else result.andExpect(status().isOk());
  }
  mvc.perform(post("/api/v1/admin/vehicles/"+id+"/approve").header("If-Match",versionFor("/api/v1/admin/vehicles/"+id+"/approve")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken)).andExpect(status().isConflict());
 }
 @Test void rejectedDriverRemainsRejectedUntilNewSubmission()throws Exception{
  UUID user=UUID.randomUUID(),admin=UUID.randomUUID();String driverToken=token(user,"PASSENGER"),adminToken=token(admin,"ADMIN");
  String application=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json").content("{\"legalName\":\"Driver Reapplication\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID driver=UUID.fromString(parse(application).get("id").asText());
  mvc.perform(post("/api/v1/admin/drivers/"+driver+"/reject").header("If-Match",versionFor("/api/v1/admin/drivers/"+driver+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"incomplete\"}"))
      .andExpect(status().isOk());
  mvc.perform(post("/api/v1/admin/drivers/"+driver+"/reject").header("If-Match",versionFor("/api/v1/admin/drivers/"+driver+"/reject")).header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",adminToken).contentType("application/json").content("{\"reason\":\"incomplete\"}"))
      .andExpect(status().isOk());
  assertThat(db.queryForObject("select status from drivers where id=?",String.class,driver)).isEqualTo("REJECTED");
  assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=? and event_type='DriverRejected'",Integer.class,driver)).isEqualTo(1);
  assertEventContracts(driver,"DriverRejected");
  mvc.perform(post("/api/v1/drivers/me/documents").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",driverToken).contentType("application/json")
      .content("{\"documentType\":\"DRIVING_LICENSE\",\"storageKey\":\"private/"+UUID.randomUUID()+"\",\"mimeType\":\"application/pdf\",\"fileSize\":1024,\"expiryDate\":\"2099-01-01\"}"))
      .andExpect(status().isOk());
  assertThat(db.queryForObject("select status from drivers where id=?",String.class,driver)).isEqualTo("UNDER_REVIEW");
 }
 @Test void driverProfileUpdateIsOwnedVersionedAuditedAndIdempotent() throws Exception {
  UUID user=UUID.randomUUID();String owner=token(user,"PASSENGER"),other=token(UUID.randomUUID(),"PASSENGER");
  String created=mvc.perform(post("/api/v1/drivers/applications").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",owner).contentType("application/json")
      .content("{\"legalName\":\"Original Driver\"}"))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  UUID driver=UUID.fromString(parse(created).path("id").asText());
  String update="{\"legalName\":\"Updated Driver\",\"expectedVersion\":0}";
  mvc.perform(put("/api/v1/drivers/me").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",other).contentType("application/json").content(update))
      .andExpect(status().isNotFound());
  mvc.perform(put("/api/v1/drivers/me").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",owner).contentType("application/json")
      .content("{\"legalName\":\"Updated Driver\"}"))
      .andExpect(status().isBadRequest());
  String result=mvc.perform(put("/api/v1/drivers/me").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",owner).header("X-Correlation-Id","profile-contract")
      .contentType("application/json").content(update))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertThat(parse(result).path("legalName").asText()).isEqualTo("Updated Driver");
  assertThat(parse(result).path("version").asLong()).isGreaterThan(0);
  mvc.perform(put("/api/v1/drivers/me").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",owner).contentType("application/json").content(update))
      .andExpect(status().isOk());
  mvc.perform(put("/api/v1/drivers/me").header("Idempotency-Key",java.util.UUID.randomUUID().toString()).header("Authorization",owner).contentType("application/json")
      .content("{\"legalName\":\"Stale Update\",\"expectedVersion\":0}"))
      .andExpect(status().isConflict());
  assertThat(db.queryForObject("select count(*) from onboarding_audit_events where driver_id=? and action='DRIVER_PROFILE_UPDATED'",Integer.class,driver)).isEqualTo(1);
  assertThat(db.queryForObject("select count(*) from onboarding_outbox where aggregate_id=? and event_type='DriverProfileUpdated'",Integer.class,driver)).isEqualTo(1);
  assertEventContracts(driver,"DriverProfileUpdated");
 }
}
