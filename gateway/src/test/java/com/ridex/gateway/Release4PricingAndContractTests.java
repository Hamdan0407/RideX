package com.ridex.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.ride.*;
import com.ridex.gateway.ride.RideModels.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class Release4PricingAndContractTests {
    @Autowired PricingService pricing;@Autowired PricingConfiguration config;@Autowired JdbcTemplate db;
    @Autowired RideService rides;@Autowired RideStateMachine states;@Autowired ObjectMapper json;@Autowired RideEventSigner signer;
    EstimateRequest route(String category){return new EstimateRequest(category,new Location(13.0827,80.2707),new Location(13.0674,80.2376));}
    @Test void versionedRuleIsAuditedAndFareUsesIntegerPaiseWithDefinedRounding(){
        UUID admin=UUID.randomUUID();String version=UUID.randomUUID().toString();
        UUID rule=config.createAndActivate(new PricingConfiguration.Rule("MINI",version,10000,1200,300,200,500,10000,0,0),admin,"fixture","pricing-audit");
        EstimateView estimate=pricing.calculate(route("MINI"));
        assertThat(estimate.currency()).isEqualTo("INR");assertThat(estimate.estimate()).isTrue();
        assertThat(estimate.pricingVersion()).isEqualTo(version);
        assertThat(estimate.estimatedDistanceMeters()).isEqualTo(3968);
        assertThat(estimate.estimatedDurationSeconds()).isEqualTo(661);
        assertThat(estimate.fare()).isEqualTo(new FareBreakdown(10000,4762,3305,200,913,0,0,0,19180));
        assertThat(db.queryForObject("select actor_id from pricing_rule_activations where activated_rule_id=?",UUID.class,rule)).isEqualTo(admin);
        assertThat(db.queryForObject("select reason from pricing_rule_activations where activated_rule_id=?",String.class,rule)).isEqualTo("fixture");
    }
    @Test void invalidRoutesAndCategoriesAreRejected(){
        assertThrows(IllegalArgumentException.class,()->pricing.calculate(route("HATCHBACK")));
        assertThrows(IllegalArgumentException.class,()->pricing.calculate(new EstimateRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0827,80.2707))));
        assertThrows(IllegalArgumentException.class,()->pricing.calculate(new EstimateRequest("BIKE",new Location(Double.NaN,80.2707),new Location(13.0674,80.2376))));
        assertThrows(IllegalArgumentException.class,()->config.createAndActivate(new PricingConfiguration.Rule("SEDAN","invalid",-1,0,0,0,0,10000,0,0),UUID.randomUUID(),"bad","bad"));
        assertThrows(IllegalArgumentException.class,()->config.createAndActivate(new PricingConfiguration.Rule("SEDAN","too-large",1_000_000_001L,0,0,0,0,10000,0,0),UUID.randomUUID(),"bad","bad"));
    }
    @Test void surgeAndDiscountStayConsistentWithTotalAndAuditPreviousVersion(){
        UUID actor=UUID.randomUUID();
        UUID first=config.createAndActivate(new PricingConfiguration.Rule("SEDAN",UUID.randomUUID().toString(),1000,0,0,0,0,15000,0,0),actor,"surge fixture","pricing-review");
        assertThat(pricing.calculate(route("SEDAN")).fare()).isEqualTo(new FareBreakdown(1000,0,0,0,0,500,0,0,1500));
        UUID second=config.createAndActivate(new PricingConfiguration.Rule("SEDAN",UUID.randomUUID().toString(),1000,0,0,0,0,10000,0,5000),actor,"discount fixture","pricing-review");
        assertThat(pricing.calculate(route("SEDAN")).fare()).isEqualTo(new FareBreakdown(1000,0,0,0,0,0,0,1000,0));
        assertThat(db.queryForObject("select previous_rule_id from pricing_rule_activations where activated_rule_id=?",UUID.class,second)).isEqualTo(first);
    }
    @Test void release4StateMachineRejectsDriverAndTerminalTransitions(){
        states.validate("REQUESTED","SEARCHING_DRIVER","SYSTEM");
        states.validate("SEARCHING_DRIVER","CANCELLED_BY_SYSTEM","SYSTEM");
        states.validate("REQUESTED","CANCELLED_BY_PASSENGER","PASSENGER");
        assertThrows(IllegalStateException.class,()->states.validate("REQUESTED","SEARCHING_DRIVER","PASSENGER"));
        assertThrows(IllegalStateException.class,()->states.validate("CANCELLED_BY_PASSENGER","SEARCHING_DRIVER","SYSTEM"));
        assertThrows(IllegalStateException.class,()->states.validate("REQUESTED","DRIVER_ASSIGNED","SYSTEM"));
    }
    @Test void requestedAndCancelledEventsUseSignedVersionedMinimalEnvelope()throws Exception{
        UUID passenger=UUID.randomUUID();
        config.createAndActivate(new PricingConfiguration.Rule("SEDAN",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"fixture","event-contract");
        var ride=rides.create(passenger,new RideRequest("SEDAN",route("SEDAN").pickup(),route("SEDAN").destination()),"event-contract");
        rides.cancel(passenger,ride.id(),new CancelRequest("Changed plans",0L),"event-contract");
        var rows=db.queryForList("select event_type,topic,partition_key,payload from ride_outbox where aggregate_id=? order by created_at",ride.id());
        assertThat(rows).hasSize(2);
        assertThat(rows.stream().map(r->r.get("event_type"))).containsExactlyInAnyOrder("RideRequested","RideCancelled");
        for(var row:rows){
            var event=json.readTree((String)row.get("payload"));
            assertThat(signer.valid(event)).isTrue();
            assertThat(event.path("eventVersion").asText()).isEqualTo("1");
            assertThat(event.path("topic").asText()).isEqualTo("ridex.ride.v1");
            assertThat(event.path("producer").asText()).isEqualTo("ride-service");
            assertThat(event.path("partitionKey").asText()).isEqualTo(ride.id().toString());
            assertThat(event.path("aggregateId").asText()).isEqualTo(ride.id().toString());
            assertThat(event.path("correlationId").asText()).isEqualTo("event-contract");
            assertThat(event.path("causationId").asText()).isNotBlank();
            assertThat(event.path("data").has("pickup")).isFalse();
            assertThat(event.path("data").has("passengerId")).isFalse();
        }
    }
}
