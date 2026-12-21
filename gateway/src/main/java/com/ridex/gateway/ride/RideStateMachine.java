package com.ridex.gateway.ride;

import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class RideStateMachine {
    private static final Map<String,Set<String>> SYSTEM=Map.of(
        "REQUESTED",Set.of("SEARCHING_DRIVER","CANCELLED_BY_SYSTEM","FAILED"),
        "SEARCHING_DRIVER",Set.of("DRIVER_ASSIGNED","CANCELLED_BY_SYSTEM","FAILED"));
    private static final Map<String,Set<String>> DRIVER=Map.of(
        "DRIVER_ASSIGNED",Set.of("DRIVER_ARRIVING","CANCELLED_BY_DRIVER"),
        "DRIVER_ARRIVING",Set.of("DRIVER_WAITING","CANCELLED_BY_DRIVER"),
        "DRIVER_WAITING",Set.of("RIDE_STARTED","CANCELLED_BY_DRIVER"),
        "RIDE_STARTED",Set.of("RIDE_COMPLETED"));
    public void validate(String current,String target,String actor){
        boolean allowed="PASSENGER".equals(actor)
            ?"CANCELLED_BY_PASSENGER".equals(target)&&Set.of("REQUESTED","SEARCHING_DRIVER","DRIVER_ASSIGNED","DRIVER_ARRIVING","DRIVER_WAITING").contains(current)
            :"SYSTEM".equals(actor)?SYSTEM.getOrDefault(current,Set.of()).contains(target)
            :"DRIVER".equals(actor)&&DRIVER.getOrDefault(current,Set.of()).contains(target);
        if(!allowed)throw new IllegalStateException("ride transition is not allowed");
    }
}
