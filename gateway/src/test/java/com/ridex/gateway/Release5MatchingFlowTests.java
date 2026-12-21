package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ridex.gateway.matching.DriverPresenceService;
import com.ridex.gateway.matching.MatchingService;
import com.ridex.gateway.matching.TripService;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named="RIDEX_TEST_REDIS",matches="true")
@SpringBootTest
class Release5MatchingFlowTests {
    @Autowired JdbcTemplate db;
    @Autowired DriverPresenceService presence;
    @Autowired MatchingService matching;
    @Autowired TripService trips;
    @Autowired RideService rides;
    @Autowired PricingConfiguration prices;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;
    @Test void approvedDriverIsMatchedOnceAndCompletesTrip(){
        redis.delete("ridex:drivers:geo:v1");
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID(),vehicle=UUID.randomUUID(),passenger=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Test Driver","APPROVED",now,now);
        db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",vehicle,driver,"BIKE",UUID.randomUUID().toString(),"APPROVED",now,now);
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"release5 fixture","release5-flow");
        assertThat(presence.online(user,"release5-flow").state()).isEqualTo("ONLINE");
        presence.location(user,new DriverPresenceService.Position(13.0827,80.2707,now.plusSeconds(1)),"release5-flow");
        var ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"release5-flow");
        matching.advance(ride.id());
        assertThat(rides.get(passenger,ride.id(),false).status()).isEqualTo("SEARCHING_DRIVER");
        var offer=matching.offers(user).stream().filter(o->o.rideId().equals(ride.id())).findFirst().orElseThrow();
        assertThat(offer.status()).isEqualTo("PENDING");
        assertThatThrownBy(()->matching.accept(user,offer.id(),offer.version()+1)).isInstanceOf(IllegalStateException.class);
        assertThat(matching.accept(user,offer.id()).status()).isEqualTo("DRIVER_ASSIGNED");
        assertThat(matching.accept(user,offer.id()).status()).isEqualTo("DRIVER_ASSIGNED");
        assertThatThrownBy(()->presence.online(user,"release5-flow")).isInstanceOf(IllegalStateException.class);
        assertThat(trips.arrive(user,ride.id()).status()).isEqualTo("DRIVER_WAITING");
        assertThat(trips.start(user,ride.id()).status()).isEqualTo("RIDE_STARTED");
        presence.location(user,new DriverPresenceService.Position(13.0829,80.2707,OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(3)),"release5-flow");
        assertThat(trips.complete(user,ride.id()).status()).isEqualTo("RIDE_COMPLETED");
        assertThat(db.queryForObject("select actual_distance_meters from rides where id=?",Long.class,ride.id())).isPositive();
        assertThat(db.queryForObject("select final_total_paise from rides where id=?",Long.class,ride.id())).isPositive();
        assertThat(db.queryForObject("select count(*) from ride_assignments where ride_id=?",Integer.class,ride.id())).isEqualTo(1);
        assertThat(db.queryForObject("select state from driver_availability where driver_id=?",String.class,driver)).isEqualTo("ONLINE");
    }
    @Test void rejectedAndExpiredOffersCannotBeAccepted(){
        redis.delete("ridex:drivers:geo:v1");
        for(UUID prior:db.queryForList("select driver_id from driver_availability where state='ONLINE'",UUID.class)){
            db.update("update driver_availability set state='OFFLINE' where driver_id=?",prior);
            redis.opsForGeo().remove("ridex:drivers:geo:v1",prior.toString());
        }
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID(),vehicle=UUID.randomUUID(),passenger=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Offer Fixture","APPROVED",now,now);
        db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",vehicle,driver,"BIKE",UUID.randomUUID().toString(),"APPROVED",now,now);
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"offer fixture","offer-test");
        presence.online(user,"offer-test");
        presence.location(user,new DriverPresenceService.Position(13.0827,80.2707,now),"offer-test");
        RideRequest request=new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376));
        var rejectedRide=rides.create(passenger,request,"offer-test");
        matching.advance(rejectedRide.id());
        var rejected=matching.offers(user).stream().filter(o->o.rideId().equals(rejectedRide.id())).findFirst().orElseThrow();
        assertThat(matching.reject(user,rejected.id()).status()).isEqualTo("REJECTED");
        assertThat(matching.reject(user,rejected.id()).status()).isEqualTo("REJECTED");
        assertThatThrownBy(()->matching.accept(user,rejected.id())).isInstanceOf(IllegalStateException.class);
        matching.advance(rejectedRide.id());
        assertThat(rides.get(passenger,rejectedRide.id(),false).status()).isEqualTo("CANCELLED_BY_SYSTEM");
        var expiredRide=rides.create(passenger,request,"offer-test");
        matching.advance(expiredRide.id());
        var expired=matching.offers(user).stream().filter(o->o.rideId().equals(expiredRide.id())).findFirst().orElseThrow();
        db.update("update driver_offers set expires_at=? where id=?",now.minusSeconds(1),expired.id());
        matching.advance(expiredRide.id());
        assertThat(matching.offer(user,expired.id()).status()).isEqualTo("EXPIRED");
        assertThatThrownBy(()->matching.accept(user,expired.id())).isInstanceOf(IllegalStateException.class);
        assertThat(rides.get(passenger,expiredRide.id(),false).status()).isEqualTo("CANCELLED_BY_SYSTEM");
    }
    @Test void passengerCancellationAfterAssignmentRecordsConfiguredFee(){
        db.update("update driver_availability set state='OFFLINE' where state='ONLINE'");
        redis.delete("ridex:drivers:geo:v1");
        UUID user=UUID.randomUUID(),driver=UUID.randomUUID(),vehicle=UUID.randomUUID(),passenger=UUID.randomUUID();
        OffsetDateTime now=OffsetDateTime.now(ZoneOffset.UTC);
        db.update("insert into drivers(id,user_id,legal_name,status,created_at,updated_at) values(?,?,?,?,?,?)",driver,user,"Fee Fixture","APPROVED",now,now);
        db.update("insert into vehicles(id,driver_id,category,registration_number,status,created_at,updated_at) values(?,?,?,?,?,?,?)",vehicle,driver,"BIKE",UUID.randomUUID().toString(),"APPROVED",now,now);
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"fee fixture","fee-test");
        presence.online(user,"fee-test");
        presence.location(user,new DriverPresenceService.Position(13.0827,80.2707,now),"fee-test");
        var ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"fee-test");
        matching.advance(ride.id());
        var offer=matching.offers(user).stream().filter(o->o.rideId().equals(ride.id())).findFirst().orElseThrow();
        matching.accept(user,offer.id());
        var assigned=rides.get(passenger,ride.id(),false);
        var cancelled=rides.cancel(passenger,ride.id(),new com.ridex.gateway.ride.RideModels.CancelRequest("plan changed",assigned.version()),"fee-test");
        assertThat(cancelled.status()).isEqualTo("CANCELLED_BY_PASSENGER");
        assertThat(cancelled.cancellationFee()).isEqualTo(2500);
        assertThat(db.queryForObject("select state from driver_availability where driver_id=?",String.class,driver)).isEqualTo("ONLINE");
        assertThat(db.queryForObject("select payload from ride_outbox where aggregate_id=? and event_type='RideCancelled'",String.class,ride.id())).contains("\"cancellationFeePaise\":2500");
        var next=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"fee-test");
        matching.advance(next.id());
        var nextOffer=matching.offers(user).stream().filter(o->o.rideId().equals(next.id())).findFirst().orElseThrow();
        matching.accept(user,nextOffer.id());
        var cancelledByDriver=trips.cancel(user,next.id(),rides.get(passenger,next.id(),false).version(),"vehicle issue");
        assertThat(cancelledByDriver.status()).isEqualTo("CANCELLED_BY_DRIVER");
        assertThat(db.queryForObject("select cancellation_reason from rides where id=?",String.class,next.id())).isEqualTo("vehicle issue");
        assertThat(db.queryForObject("select reason from ride_audit_events where ride_id=? and action='RideCancelled'",String.class,next.id())).isEqualTo("vehicle issue");
    }
}
