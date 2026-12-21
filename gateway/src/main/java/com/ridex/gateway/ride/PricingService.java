package com.ridex.gateway.ride;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ridex.gateway.ride.RideModels.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class PricingService {
    private final JdbcTemplate db;
    private final RouteEstimator routes;
    private final ObjectMapper json;
    public PricingService(JdbcTemplate db,RouteEstimator routes,ObjectMapper json){this.db=db;this.routes=routes;this.json=json;}
    public static final class PricingUnavailable extends RuntimeException {}

    @org.springframework.transaction.annotation.Transactional
    public EstimateView quote(UUID passenger,EstimateRequest request){
        EstimateView estimate=calculate(request);
        saveEstimate(passenger,request,estimate);
        return estimate;
    }

    public EstimateView calculate(EstimateRequest request) {
        if(!Set.of("BIKE","MINI","SEDAN").contains(request.category()))
            throw new IllegalArgumentException("unsupported vehicle category");
        RouteEstimator.Route route=routes.estimate(request.pickup(),request.destination());
        var rows=db.queryForList("select p.pricing_version,p.base_paise,p.distance_paise_per_km,p.time_paise_per_minute,p.booking_paise,p.tax_basis_points,p.surge_basis_points,p.waiting_paise,p.discount_paise from pricing_rules p join active_pricing_rules a on a.rule_id=p.id and a.category=p.category where a.category=?",request.category());
        if(rows.size()!=1)throw new PricingUnavailable();
        Map<String,Object> rule=rows.get(0);
        FareBreakdown fare=fare(rule,route.distanceMeters(),route.durationSeconds());
        return new EstimateView(UUID.randomUUID(),"INR",request.category(),route.distanceMeters(),route.durationSeconds(),
            fare,(String)rule.get("pricing_version"),OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5),true);
    }
    public long finalFare(String category,String pricingVersion,long actualDistanceMeters,long actualDurationSeconds){
        if(actualDistanceMeters<0||actualDurationSeconds<0)throw new IllegalArgumentException("invalid actual trip metrics");
        var rules=db.queryForList("select pricing_version,base_paise,distance_paise_per_km,time_paise_per_minute,booking_paise,tax_basis_points,surge_basis_points,waiting_paise,discount_paise from pricing_rules where category=? and pricing_version=?",category,pricingVersion);
        if(rules.size()!=1)throw new PricingUnavailable();
        return fare(rules.get(0),actualDistanceMeters,actualDurationSeconds).totalEstimatedFare();
    }
    private FareBreakdown fare(Map<String,Object> rule,long distanceMeters,long durationSeconds){
        long base=number(rule,"base_paise");
        long distance=round(BigDecimal.valueOf(number(rule,"distance_paise_per_km"))
            .multiply(BigDecimal.valueOf(distanceMeters)).divide(BigDecimal.valueOf(1000),6,RoundingMode.HALF_UP));
        long time=round(BigDecimal.valueOf(number(rule,"time_paise_per_minute"))
            .multiply(BigDecimal.valueOf(durationSeconds)).divide(BigDecimal.valueOf(60),6,RoundingMode.HALF_UP));
        long booking=number(rule,"booking_paise"),waiting=number(rule,"waiting_paise"),configuredDiscount=number(rule,"discount_paise");
        long core=Math.addExact(Math.addExact(base,distance),time);
        long surge=round(BigDecimal.valueOf(core).multiply(BigDecimal.valueOf(number(rule,"surge_basis_points")-10000))
            .divide(BigDecimal.valueOf(10000),6,RoundingMode.HALF_UP));
        long beforeDiscount=Math.addExact(Math.addExact(core,booking),Math.addExact(surge,waiting));
        long discount=Math.min(beforeDiscount,configuredDiscount);
        long beforeTax=Math.subtractExact(beforeDiscount,discount);
        long tax=round(BigDecimal.valueOf(beforeTax).multiply(BigDecimal.valueOf(number(rule,"tax_basis_points")))
            .divide(BigDecimal.valueOf(10000),6,RoundingMode.HALF_UP));
        long total=Math.addExact(beforeTax,tax);
        return new FareBreakdown(base,distance,time,booking,tax,surge,waiting,discount,total);
    }
    public void saveEstimate(UUID passenger,EstimateRequest request,EstimateView estimate) {
        try {
            db.update("insert into fare_estimates(id,passenger_id,category,pickup_latitude,pickup_longitude,destination_latitude,destination_longitude,distance_meters,duration_seconds,total_paise,currency,pricing_version,breakdown_json,expires_at,created_at) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                estimate.estimateId(),passenger,request.category(),request.pickup().latitude(),request.pickup().longitude(),
                request.destination().latitude(),request.destination().longitude(),estimate.estimatedDistanceMeters(),
                estimate.estimatedDurationSeconds(),estimate.fare().totalEstimatedFare(),"INR",estimate.pricingVersion(),
                json.writeValueAsString(estimate.fare()),estimate.expiresAt(),OffsetDateTime.now(ZoneOffset.UTC));
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("estimate serialization failed",e);}
    }
    private long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private long round(BigDecimal value){return value.setScale(0,RoundingMode.HALF_UP).longValueExact();}
}
