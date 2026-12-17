package com.paylink;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class DemoUiTest {

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @LocalServerPort private int port;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Test
  void demoPageIsServedWithoutAuthenticationWithCoreSections() throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/"))
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build();
    HttpResponse<String> response;
    try (HttpClient client = HttpClient.newHttpClient()) {
      response = client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    assertEquals(200, response.statusCode(), response.body());
    assertTrue(
        response.headers().firstValue("Content-Type").orElse("").contains("text/html"),
        "Demo page must be served as HTML");
    String body = response.body();
    assertTrue(body.contains("PayLink Demo"), "Missing demo page title");
    for (String element :
        new String[] {
          "id=\"register-form\"",
          "id=\"login-form\"",
          "id=\"verify-button\"",
          "id=\"topup-form\"",
          "id=\"wallet-panel\"",
          "id=\"billers-panel\"",
          "id=\"payments-panel\"",
          "id=\"activity-panel\""
        }) {
      assertTrue(body.contains(element), "Missing UI element " + element);
    }
    for (String path :
        new String[] {
          "/api/v1/auth/register",
          "/api/v1/auth/login",
          "/api/v1/me/verification",
          "/api/v1/wallet/topups/card",
          "/api/v1/wallet",
          "/api/v1/billers"
        }) {
      assertTrue(body.contains(path), "Demo page is not wired to " + path);
    }
  }
}
