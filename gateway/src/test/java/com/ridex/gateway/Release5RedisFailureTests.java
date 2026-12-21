package com.ridex.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.ridex.gateway.matching.MatchingService;
import com.ridex.gateway.ride.PricingConfiguration;
import com.ridex.gateway.ride.RideModels.Location;
import com.ridex.gateway.ride.RideModels.RideRequest;
import com.ridex.gateway.ride.RideService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class Release5RedisFailureTests {
    @Autowired JdbcTemplate db;
    @Autowired PricingConfiguration prices;
    @Autowired RideService rides;
    @Autowired MatchingService matching;
    @MockBean StringRedisTemplate redis;
    @Test void redisFailureRollsBackMatchingStateAndOutbox(){
        UUID passenger=UUID.randomUUID();
        prices.createAndActivate(new PricingConfiguration.Rule("BIKE",UUID.randomUUID().toString(),10000,1200,300,200,500,10000,0,0),passenger,"redis failure fixture","redis-failure");
        var ride=rides.create(passenger,new RideRequest("BIKE",new Location(13.0827,80.2707),new Location(13.0674,80.2376)),"redis-failure");
        when(redis.opsForGeo()).thenThrow(new RedisConnectionFailureException("test outage"));
        assertThatThrownBy(()->matching.advance(ride.id())).isInstanceOf(RedisConnectionFailureException.class);
        assertThat(rides.get(passenger,ride.id(),false).status()).isEqualTo("REQUESTED");
        assertThat(db.queryForObject("select count(*) from ride_outbox where aggregate_id=?",Integer.class,ride.id())).isEqualTo(1);
    }
}
