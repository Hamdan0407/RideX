package com.ridex.gateway.health;
import org.springframework.web.bind.annotation.*; import java.util.Map;
@RestController @RequestMapping("/actuator") public class MetricsController {
 @GetMapping("/metrics") public Map<String,Object> metrics(){return Map.of("name","ridex_gateway_requests","measurements",java.util.List.of(Map.of("statistic","COUNT","value",0)));}
}
