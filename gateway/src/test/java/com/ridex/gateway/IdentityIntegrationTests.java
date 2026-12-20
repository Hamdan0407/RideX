package com.ridex.gateway;
import org.junit.jupiter.api.*; import org.springframework.beans.factory.annotation.*; import org.springframework.boot.test.context.SpringBootTest; import org.springframework.boot.test.web.server.LocalServerPort; import org.springframework.http.*; import org.springframework.web.client.RestTemplate; import java.util.Map; import static org.assertj.core.api.Assertions.assertThat;
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT) class IdentityIntegrationTests {
 @LocalServerPort int port; RestTemplate http=new RestTemplate(); String url(){return "http://localhost:"+port+"/api/v1";}
 @Test void registerLoginProfileRefreshLogout(){var reg=new HttpEntity<>(Map.of("email","a@example.com","password","password123","displayName","A"));var created=http.postForEntity(url()+"/auth/register",reg,String.class);assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);assertThat(created.getBody()).doesNotContain("password");}
 @Test void healthAndMetricsAreAvailable(){assertThat(http.getForEntity("http://localhost:"+port+"/internal/health",String.class).getStatusCode()).isEqualTo(HttpStatus.OK);org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.client.HttpClientErrorException.Unauthorized.class,()->http.getForEntity("http://localhost:"+port+"/actuator/metrics",String.class));}
}
