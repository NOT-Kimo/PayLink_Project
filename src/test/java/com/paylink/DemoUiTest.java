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
  void demoWebAppPagesAndAssetsAreServedWithoutAuthentication() throws Exception {
    assertPage("/", "PayLink", "href=\"login.html\"", "href=\"register.html\"");
    assertPage("/login.html", "id=\"login-form\"", "href=\"register.html\"");
    assertPage("/register.html", "id=\"register-form\"", "href=\"login.html\"");
    assertPage(
        "/dashboard.html",
        "id=\"wallet-panel\"",
        "id=\"verify-button\"",
        "href=\"topup.html\"",
        "href=\"billers.html\"",
        "href=\"pay-bill.html\"");
    assertPage("/topup.html", "id=\"topup-form\"");
    assertPage("/billers.html", "id=\"billers-list\"");
    assertPage("/pay-bill.html", "id=\"payments-panel\"");

    HttpResponse<String> css = get("/css/app.css");
    assertEquals(200, css.statusCode(), css.body());
    assertTrue(css.body().contains(":root"), "Shared stylesheet is missing");
    assertTrue(
        css.headers().firstValue("Content-Type").orElse("").contains("text/css"),
        "Stylesheet must be served as CSS");

    HttpResponse<String> script = get("/js/app.js");
    assertEquals(200, script.statusCode(), script.body());
    assertTrue(
        script.headers().firstValue("Content-Type").orElse("").contains("javascript"),
        "Shared script must be served as JavaScript");
    for (String path :
        new String[] {
          "/api/v1/auth/register",
          "/api/v1/auth/login",
          "/api/v1/me/verification",
          "/api/v1/wallet/topups/card",
          "/api/v1/wallet",
          "/api/v1/billers"
        }) {
      assertTrue(script.body().contains(path), "App script is not wired to " + path);
    }
  }

  private void assertPage(String path, String... markers) throws Exception {
    HttpResponse<String> response = get(path);
    assertEquals(200, response.statusCode(), path + " returned " + response.body());
    assertTrue(
        response.headers().firstValue("Content-Type").orElse("").contains("text/html"),
        path + " must be served as HTML");
    for (String marker : markers) {
      assertTrue(response.body().contains(marker), path + " is missing " + marker);
    }
  }

  private HttpResponse<String> get(String path) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build();
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }
}
