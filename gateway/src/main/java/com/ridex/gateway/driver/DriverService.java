package com.ridex.gateway.driver;
import org.springframework.jdbc.core.JdbcTemplate; import org.springframework.stereotype.Service; import org.springframework.transaction.annotation.Transactional; import java.time.OffsetDateTime; import java.util.*;
import com.ridex.gateway.driver.DriverModels.*;
@Service public class DriverService { private final JdbcTemplate db; private final OnboardingOutboxService outbox; private final DriverStatusService statuses; public DriverService(JdbcTemplate db,OnboardingOutboxService outbox,DriverStatusService statuses){this.db=db;this.outbox=outbox;this.statuses=statuses;}
 @Transactional public DriverView apply(UUID user,ApplicationRequest r,String c){var existing=db.query("select id,user_id,legal_name,status,version from drivers where user_id=?",(x,n)->new DriverView(UUID.fromString(x.getString(1)),UUID.fromString(x.getString(2)),x.getString(3),x.getString(4),x.getLong(5)),user); if(!existing.isEmpty())return existing.get(0);UUID id=UUID.randomUUID();var now=OffsetDateTime.now();db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",id,user,r.legalName(),"APPLICATION_STARTED",now,now);audit(id,null,null,user,"DRIVER_REGISTERED",c,null);outbox.enqueue(id,"Driver","DriverRegistered","ridex.driver.v1",c,"{\"driverId\":\""+id+"\",\"userId\":\""+user+"\"}");return new DriverView(id,user,r.legalName(),"APPLICATION_STARTED",0);}
 public DriverView me(UUID user){return db.queryForObject("select id,user_id,legal_name,status,version from drivers where user_id=?",(x,n)->new DriverView(UUID.fromString(x.getString(1)),UUID.fromString(x.getString(2)),x.getString(3),x.getString(4),x.getLong(5)),user);}
 @Transactional public DriverView updateProfile(UUID user,ProfileRequest request,String correlation){
  DriverView before=me(user);
  if(before.legalName().equals(request.legalName()))return before;
  if(before.version()!=request.expectedVersion())throw new IllegalStateException("optimistic lock conflict");
  int changed=db.update("update drivers set legal_name=?,admin_approved=false,updated_at=?,version=version+1 where id=? and user_id=? and version=?",
      request.legalName(),OffsetDateTime.now(),before.id(),user,request.expectedVersion());
  if(changed!=1)throw new IllegalStateException("optimistic lock conflict");
  audit(before.id(),null,null,user,"DRIVER_PROFILE_UPDATED",correlation,null);
  outbox.enqueue(before.id(),"Driver","DriverProfileUpdated","ridex.driver.v1",correlation,
      "{\"driverId\":\""+before.id()+"\",\"userId\":\""+user+"\"}");
  statuses.recalculate(before.id(),correlation);
  return me(user);
 }
 public List<Map<String,Object>> documents(UUID user){return db.queryForList("select id,driver_id,vehicle_id,document_type,mime_type,file_size,expiry_date,status,submitted_at,reviewed_at,version from driver_documents where driver_id=? order by submitted_at",me(user).id());}
 public List<Map<String,Object>> vehicles(UUID user){return db.queryForList("select id,driver_id,category,brand,model,color,manufacturing_year,seating_capacity,status,created_at,updated_at,version from vehicles where driver_id=? order by created_at",me(user).id());}
 public Map<String,Object> vehicle(UUID user,UUID vehicleId){return db.queryForMap("select id,driver_id,category,brand,model,color,manufacturing_year,seating_capacity,status,created_at,updated_at,version from vehicles where id=? and driver_id=?",vehicleId,me(user).id());}
 @Transactional public VehicleView resubmitVehicle(UUID user,UUID vehicleId,VehicleRequest r,String c){DriverView d=me(user);var rows=db.queryForList("select status,version,registration_number from vehicles where id=? and driver_id=?",vehicleId,d.id());if(rows.isEmpty())throw new java.util.NoSuchElementException("vehicle not found");var row=rows.get(0);if(!"REJECTED".equals(row.get("status")))throw new IllegalStateException("vehicle is not rejected");if(!Set.of("BIKE","MINI","SEDAN").contains(r.category()))throw new IllegalArgumentException("invalid category");if(!r.registrationNumber().equals(row.get("registration_number")))throw new IllegalArgumentException("registration number cannot change during resubmission");int changed=db.update("update vehicles set category=?,brand=?,model=?,color=?,manufacturing_year=?,seating_capacity=?,status='PENDING_VERIFICATION',rejection_reason=null,reviewed_at=null,reviewer_id=null,updated_at=?,version=version+1 where id=? and driver_id=? and version=?",r.category(),r.brand(),r.model(),r.color(),r.manufacturingYear(),r.seatingCapacity(),OffsetDateTime.now(),vehicleId,d.id(),row.get("version"));if(changed!=1)throw new IllegalStateException("optimistic lock conflict");audit(d.id(),vehicleId,null,user,"VEHICLE_RESUBMITTED",c,null);outbox.enqueue(vehicleId,"Vehicle","VehicleRegistered","ridex.driver.v1",c,"{\"vehicleId\":\""+vehicleId+"\",\"driverId\":\""+d.id()+"\",\"category\":\""+r.category()+"\"}");statuses.recalculate(d.id(),c);return new VehicleView(vehicleId,d.id(),r.category(),r.registrationNumber(),"PENDING_VERIFICATION");}
 @Transactional public void document(UUID user,DocumentRequest r,String c){resumeIfRejected(user);submitDocument(user,null,r,c);}
 @Transactional public void deleteDocument(UUID user,UUID documentId,String c){
  DriverView driver=me(user);
  var rows=db.queryForList("select vehicle_id from driver_documents where id=? and driver_id=? for update",documentId,driver.id());
  if(rows.isEmpty())throw new NoSuchElementException("document not found");
  UUID vehicle=(UUID)rows.get(0).get("vehicle_id");
  db.update("delete from driver_documents where id=? and driver_id=?",documentId,driver.id());
  db.update("update drivers set admin_approved=false,version=version+1,updated_at=? where id=?",OffsetDateTime.now(),driver.id());
  audit(driver.id(),vehicle,documentId,user,"DOCUMENT_DELETED",c,null);
  outbox.enqueue(driver.id(),"Driver","DriverDocumentDeleted","ridex.driver.v1",c,
      "{\"driverId\":\""+driver.id()+"\",\"documentId\":\""+documentId+"\"}");
  statuses.recalculate(driver.id(),c);
 }
 @Transactional public void vehicleDocument(UUID user,UUID vehicleId,DocumentRequest r,String c){resumeIfRejected(user);submitDocument(user,vehicleId,r,c);}
 private void resumeIfRejected(UUID user){db.update("update drivers set status='UNDER_REVIEW',admin_approved=false,version=version+1,updated_at=? where user_id=? and status='REJECTED'",OffsetDateTime.now(),user);}
 private void submitDocument(UUID user,UUID vehicleId,DocumentRequest r,String c){DriverView d=me(user);if(!r.storageKey().matches("[A-Za-z0-9._/-]+")||r.storageKey().contains(".."))throw new IllegalArgumentException("invalid storage key");if(!Set.of("image/jpeg","image/png","application/pdf").contains(r.mimeType())||r.fileSize()<1||r.fileSize()>10485760)throw new IllegalArgumentException("invalid file metadata");Set<String> types=vehicleId==null?Set.of("DRIVING_LICENSE","GOVERNMENT_ID","DRIVER_PHOTO"):Set.of("VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE");if(!types.contains(r.documentType()))throw new IllegalArgumentException("invalid document type");if(Set.of("DRIVING_LICENSE","INSURANCE","POLLUTION_CERTIFICATE").contains(r.documentType())&&r.expiryDate()==null)throw new IllegalArgumentException("expiry date required");if(vehicleId!=null&&db.queryForObject("select count(*) from vehicles where id=? and driver_id=?",Integer.class,vehicleId,d.id())!=1)throw new IllegalArgumentException("vehicle ownership mismatch");UUID id=UUID.randomUUID();db.update("insert into driver_documents(id,driver_id,vehicle_id,document_type,storage_key,mime_type,file_size,expiry_date,status,submitted_at) values(?,?,?,?,?,?,?,?,?,?)",id,d.id(),vehicleId,r.documentType(),r.storageKey(),r.mimeType(),r.fileSize(),r.expiryDate(),"SUBMITTED",OffsetDateTime.now());audit(d.id(),vehicleId,id,user,"DOCUMENT_SUBMITTED",c,null);outbox.enqueue(d.id(),"Driver","DriverDocumentsSubmitted","ridex.driver.v1",c,"{\"driverId\":\""+d.id()+"\",\"documentId\":\""+id+"\",\"documentTypes\":[\""+r.documentType()+"\"]}");statuses.recalculate(d.id(),c);}
 @Transactional public VehicleView vehicle(UUID user,VehicleRequest r,String c){
  if(!Set.of("BIKE","MINI","SEDAN").contains(r.category()))throw new IllegalArgumentException("invalid vehicle category");
  DriverView d=me(user);UUID id=UUID.randomUUID();db.update("insert into vehicles(id,driver_id,category,registration_number,brand,model,color,manufacturing_year,seating_capacity,status,created_at,updated_at) values(?,?,?,?,?,?,?,?,?,?,?,?)",id,d.id(),r.category(),r.registrationNumber(),r.brand(),r.model(),r.color(),r.manufacturingYear(),r.seatingCapacity(),"PENDING_VERIFICATION",OffsetDateTime.now(),OffsetDateTime.now());audit(d.id(),id,null,user,"VEHICLE_REGISTERED",c,null);outbox.enqueue(id,"Vehicle","VehicleRegistered","ridex.driver.v1",c,"{\"vehicleId\":\""+id+"\",\"driverId\":\""+d.id()+"\",\"category\":\""+r.category()+"\"}");statuses.recalculate(d.id(),c);return new VehicleView(id,d.id(),r.category(),r.registrationNumber(),"PENDING_VERIFICATION");}
 @Transactional public void reviewDriver(UUID id,boolean approve,UUID actor,String c,String reason,long expectedVersion){
  var rows=db.queryForList("select status,version,admin_approved from drivers where id=? for update",id);
  if(rows.isEmpty())throw new NoSuchElementException("driver not found");
  var row=rows.get(0);
  if(((Number)row.get("version")).longValue()!=expectedVersion)throw new IllegalStateException("optimistic lock conflict");
  if(approve){
   if("APPROVED".equals(row.get("status"))&&Boolean.TRUE.equals(row.get("admin_approved")))return;
   if(!statuses.complete(id,null,List.of("DRIVING_LICENSE","GOVERNMENT_ID","DRIVER_PHOTO")))throw new IllegalStateException("driver documents incomplete");
   var vehicles=db.queryForList("select id from vehicles where driver_id=? and status='APPROVED'",UUID.class,id);
   if(vehicles.stream().noneMatch(v->statuses.complete(id,v,List.of("VEHICLE_REGISTRATION_CERTIFICATE","INSURANCE","POLLUTION_CERTIFICATE"))))throw new IllegalStateException("vehicle incomplete");
   int changed=db.update("update drivers set admin_approved=true where id=? and version=?",id,expectedVersion);
   if(changed!=1)throw new IllegalStateException("optimistic lock conflict");
   statuses.recalculate(id,c);return;
  }
  if(reason==null||reason.isBlank())throw new IllegalArgumentException("rejection reason required");
  if("REJECTED".equals(row.get("status")))return;
  int changed=db.update("update drivers set status=?,admin_approved=false,updated_at=?,version=version+1 where id=? and version=?","REJECTED",OffsetDateTime.now(),id,expectedVersion);
  if(changed!=1)throw new IllegalStateException("optimistic lock conflict");
  audit(id,null,null,actor,"DRIVER_REJECTED",c,reason);
  outbox.enqueue(id,"Driver","DriverRejected","ridex.driver.v1",c,"{\"driverId\":\""+id+"\"}");
 }
 private void audit(UUID d,UUID v,UUID doc,UUID actor,String action,String c,String reason){db.update("insert into onboarding_audit_events(id,driver_id,vehicle_id,document_id,actor_id,action,outcome,reason,correlation_id,created_at) values(?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),d,v,doc,actor,action,"SUCCESS",reason,c,OffsetDateTime.now());}
}
