package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.ridex.gateway.matching.DriverPresenceService;
import com.ridex.gateway.matching.MatchingService;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_POSTGIS_URL",matches="jdbc:postgresql:.*")
@SpringBootTest(properties={"spring.datasource.url=${RIDEX_TEST_POSTGIS_URL}","spring.datasource.username=${RIDEX_TEST_POSTGIS_USER}","spring.datasource.password=${RIDEX_TEST_POSTGIS_PASSWORD}","spring.datasource.driver-class-name=org.postgresql.Driver"})
class Release5PostgisRedisTests {
    @Autowired JdbcTemplate db;
    @Autowired DriverPresenceService presence;
    @Autowired MatchingService matching;
    @Autowired PricingConfiguration pricing;
    @Autowired RideService rides;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;
    @Test void realPostgisAndRedisStoreCurrentPosition(){
        assertThat(db.queryForObject("select count(*) from flyway_schema_history where success=true",Integer.class)).isGreaterThanOrEqualTo(12);
        assertThat(db.queryForObject("select PostGIS_Version()",String.class)).isNotBlank();
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"PostGIS Fixture","APPROVED",now,now);
        presence.online(user,"postgis-test");
        presence.location(user,new DriverPresenceService.Position(13.0827,80.2707,now),"postgis-test");
        assertThat(db.queryForObject("select ST_AsText(position::geometry) from driver_availability where driver_id=?",String.class,driver)).isEqualTo("POINT(80.2707 13.0827)");
    }
    @Test void concurrentOffersCannotAssignOneDriverTwice()throws Exception{
        redis.delete("ridex:drivers:geo:v1");
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID(),vehicle=UUID.randomUUID(),passenger=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Race Fixture","APPROVED",now,now);
        db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",vehicle,driver,"BIKE",UUID.randomUUID().toString(),"APPROVED",now,now);
        pricing.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"race fixture","race-test");
        presence.online(user,"race-test");
        presence.location(user,new DriverPresenceService.Position(13.0827,80.2707,now),"race-test");
        RideRequest request=new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376));
        var first=rides.create(passenger,request,"race-test");var second=rides.create(passenger,request,"race-test");
        matching.advance(first.id());
        // Simulate a pre-existing duplicate offer from an older worker version;
        // acceptance must still enforce the single active assignment invariant.
        db.update("update rides set status='SEARCHING_DRIVER',version=version+1 where id=?",second.id());
        UUID attempt=UUID.randomUUID();
        db.update("insert into ride_matching_attempts(id,ride_id,attempt_number,status,correlation_id,created_at,updated_at) values(?,?,?,?,?,?,?)",attempt,second.id(),1,"OFFERED","race-test",now,now);
        db.update("insert into driver_offers(id,ride_id,driver_id,attempt_id,status,expires_at,created_at) values(?,?,?,?,?,?,?)",UUID.randomUUID(),second.id(),driver,attempt,"PENDING",now.plusSeconds(20),now);
        var offers=matching.offers(user).stream().filter(o->o.rideId().equals(first.id())||o.rideId().equals(second.id())).toList();
        assertThat(offers).hasSize(2);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        var go=new java.util.concurrent.CountDownLatch(1);
        try{
            var a=pool.submit(()->{go.await();try{matching.accept(user,offers.get(0).id());return "ok";}catch(RuntimeException failure){return failure.getClass().getSimpleName()+":"+failure.getMessage();}});
            var b=pool.submit(()->{go.await();try{matching.accept(user,offers.get(1).id());return "ok";}catch(RuntimeException failure){return failure.getClass().getSimpleName()+":"+failure.getMessage();}});
            go.countDown();
            var results=java.util.List.of(a.get(),b.get());
            assertThat(results).contains("ok");
            assertThat(results).filteredOn("ok"::equals).hasSize(1);
        }finally{pool.shutdownNow();}
        assertThat(db.queryForObject("select count(*) from ride_assignments where driver_id=? and active=true",Integer.class,driver)).isEqualTo(1);
    }
    @Test void presenceIndexRebuildsFromPostgresAfterCacheLoss(){
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now();
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Recovery Fixture","APPROVED",now,now);
        presence.online(user,"recovery-test");
        presence.location(user,new DriverPresenceService.Position(13.0827,80.2707,now),"recovery-test");
        redis.opsForGeo().remove("ridex:drivers:geo:v1",driver.toString());
        assertThat(redis.opsForGeo().position("ridex:drivers:geo:v1",driver.toString()).get(0)).isNull();
        new com.ridex.gateway.matching.PresenceRecoveryJob(db,redis).reconcile();
        assertThat(redis.opsForGeo().position("ridex:drivers:geo:v1",driver.toString()).get(0)).isNotNull();
    }
    @Test void concurrentMatchingWorkersReserveDistinctDrivers()throws Exception{
        redis.delete("ridex:drivers:geo:v1");
        UUID passenger=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now();
        pricing.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"parallel fixture","parallel-match");
        UUID[] users={UUID.randomUUID(),UUID.randomUUID()};
        for(int i=0;i<2;i++){
            UUID id=UUID.randomUUID();
            db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",id,users[i],"Parallel Driver","APPROVED",now,now);
            db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",UUID.randomUUID(),id,"BIKE",UUID.randomUUID().toString(),"APPROVED",now,now);
            presence.online(users[i],"parallel-match");
            presence.location(users[i],new DriverPresenceService.Position(13.0827+i*0.001,80.2707,now),"parallel-match");
        }
        RideRequest request=new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376));
        var first=rides.create(passenger,request,"parallel-match");var second=rides.create(passenger,request,"parallel-match");
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);var go=new java.util.concurrent.CountDownLatch(1);
        try{
            var a=pool.submit(()->{go.await();matching.advance(first.id());return true;});
            var b=pool.submit(()->{go.await();matching.advance(second.id());return true;});
            go.countDown();assertThat(a.get()).isTrue();assertThat(b.get()).isTrue();
        }finally{pool.shutdownNow();}
        var drivers=db.queryForList("select driver_id from driver_offers where ride_id in (?,?) and status='PENDING'",UUID.class,first.id(),second.id());
        assertThat(drivers).hasSize(2).doesNotHaveDuplicates();
    }
    @Test void locationAndMatchingLoadPreserveOneOfferPerDriver(){
        redis.delete("ridex:drivers:geo:v1");
        UUID passenger=UUID.randomUUID();OffsetDateTime now=OffsetDateTime.now();
        pricing.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"load fixture","load-test");
        java.util.List<UUID> driverIds=new java.util.ArrayList<>();
        long started=System.nanoTime();
        for(int i=0;i<100;i++){
            UUID user=UUID.randomUUID(),driver=UUID.randomUUID();driverIds.add(driver);
            db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Load Driver","APPROVED",now,now);
            db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",UUID.randomUUID(),driver,"BIKE",UUID.randomUUID().toString(),"APPROVED",now,now);
            presence.online(user,"load-test");
            presence.location(user,new DriverPresenceService.Position(13.0827+i*0.00001,80.2707,OffsetDateTime.now()),"load-test");
        }
        RideRequest request=new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376));
        java.util.List<UUID> rideIds=new java.util.ArrayList<>();
        for(int i=0;i<100;i++){var ride=rides.create(passenger,request,"load-test");rideIds.add(ride.id());matching.advance(ride.id());}
        var offers=db.queryForList("select driver_id from driver_offers where status='PENDING' and ride_id in (select id from rides where passenger_id=?)",UUID.class,passenger);
        assertThat(offers).hasSize(100).doesNotHaveDuplicates();
        for(int i=0;i<500;i++)assertThat(redis.opsForGeo().radius("ridex:drivers:geo:v1",new org.springframework.data.geo.Circle(new org.springframework.data.geo.Point(80.2707,13.0827),new org.springframework.data.geo.Distance(5,org.springframework.data.geo.Metrics.KILOMETERS)))).isNotNull();
        long elapsedMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
        org.slf4j.LoggerFactory.getLogger(getClass()).info("Release5 local load smoke 100 location updates, 100 matching attempts, 500 Redis GEO searches elapsedMs={}",elapsedMs);
    }
    @Test void flywayUpgradesAnIsolatedRelease4SchemaToRelease5(){
        String schema="r5_upgrade_"+UUID.randomUUID().toString().replace("-","").substring(0,12);
        String url=System.getenv("RIDEX_TEST_POSTGIS_URL"),user=System.getenv("RIDEX_TEST_POSTGIS_USER"),password=System.getenv("RIDEX_TEST_POSTGIS_PASSWORD");
        try{
            var release4=org.flywaydb.core.Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).locations("classpath:db/migration").target("10").load();
            release4.migrate();
            assertThat(db.queryForObject("select count(*) from "+schema+".flyway_schema_history where success=true and version is not null",Integer.class)).isEqualTo(10);
            var release5=org.flywaydb.core.Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).locations("classpath:db/migration").target("13").load();
            release5.migrate();
            assertThat(db.queryForObject("select count(*) from "+schema+".flyway_schema_history where success=true and version is not null",Integer.class)).isEqualTo(13);
            assertThat(db.queryForObject("select count(*) from information_schema.columns where table_schema=? and table_name='driver_availability' and column_name='position'",Integer.class,schema)).isEqualTo(1);
        }finally{db.execute("drop schema if exists "+schema+" cascade");}
    }
}
