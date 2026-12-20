package com.ridex.gateway;

import com.ridex.gateway.common.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.web.client.RestTemplate;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationTests {
    @LocalServerPort int port;
    @Test void healthReturnsCorrelationId() {
        ResponseEntity<String> response = new RestTemplate().getForEntity("http://localhost:" + port + "/internal/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(CorrelationIdFilter.HEADER)).isNotBlank();
        assertThat(response.getBody()).contains("UP");
    }
}
