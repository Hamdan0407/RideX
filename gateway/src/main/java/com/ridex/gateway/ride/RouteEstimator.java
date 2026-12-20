package com.ridex.gateway.ride;

import com.ridex.gateway.ride.RideModels.Location;
import org.springframework.stereotype.Component;

/** Deterministic server-side baseline; replace with approved route-provider data before launch. */
@Component
public class RouteEstimator {
    public record Route(long distanceMeters,long durationSeconds) {}
    public Route estimate(Location pickup,Location destination) {
        validate(pickup);validate(destination);
        double lat1=Math.toRadians(pickup.latitude()),lat2=Math.toRadians(destination.latitude());
        double dLat=lat2-lat1,dLon=Math.toRadians(destination.longitude()-pickup.longitude());
        double a=Math.pow(Math.sin(dLat/2),2)+Math.cos(lat1)*Math.cos(lat2)*Math.pow(Math.sin(dLon/2),2);
        long meters=Math.round(6371000d*2*Math.atan2(Math.sqrt(a),Math.sqrt(1-a)));
        if(meters<100)throw new IllegalArgumentException("pickup and destination must differ");
        if(meters>100000)throw new IllegalArgumentException("route exceeds launch service area");
        return new Route(meters,Math.max(60,Math.round(meters/6d)));
    }
    private void validate(Location point) {
        if(point==null||point.latitude()==null||point.longitude()==null||
            !Double.isFinite(point.latitude())||!Double.isFinite(point.longitude())||
            point.latitude()< -90||point.latitude()>90||point.longitude()< -180||point.longitude()>180)
            throw new IllegalArgumentException("invalid coordinates");
        if(point.latitude()<12.7||point.latitude()>13.4||point.longitude()<79.9||point.longitude()>80.5)
            throw new IllegalArgumentException("outside Chennai launch area");
    }
}
