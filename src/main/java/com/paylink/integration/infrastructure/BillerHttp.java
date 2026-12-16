package com.paylink.integration.infrastructure;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class BillerHttp {

  private BillerHttp() {}

  static URI absoluteHttpUri(String value, String name) {
    try {
      URI uri = URI.create(value);
      String scheme = uri.getScheme();
      if (uri.getHost() == null
          || scheme == null
          || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
        throw new IllegalArgumentException(name + " must be an absolute http or https URL");
      }
      return uri;
    } catch (IllegalArgumentException malformed) {
      throw new IllegalArgumentException(
          name + " must be an absolute http or https URL", malformed);
    }
  }

  static Duration positiveDeadline(Duration deadline) {
    if (deadline == null || deadline.isZero() || deadline.isNegative()) {
      throw new IllegalArgumentException("deadline must be positive");
    }
    return deadline;
  }

  static HttpClient client(Duration deadline) {
    return HttpClient.newBuilder()
        .connectTimeout(positiveDeadline(deadline))
        .version(HttpClient.Version.HTTP_1_1)
        .build();
  }

  static Optional<HttpResponse<String>> send(HttpClient client, HttpRequest request) {
    try {
      return Optional.of(client.send(request, HttpResponse.BodyHandlers.ofString()));
    } catch (IOException unavailable) {
      return Optional.empty();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
  }

  static Optional<String> input(Map<String, String> inputs, String fieldCode) {
    String value = inputs.get(fieldCode);
    return value == null || value.isBlank() ? Optional.empty() : Optional.of(value);
  }

  static Optional<String> text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      return Optional.empty();
    }
    return Optional.of(value.asString());
  }

  static Optional<BigDecimal> decimal(JsonNode node, String field) {
    Optional<String> value = text(node, field);
    if (value.isEmpty()) {
      return Optional.empty();
    }
    try {
      return Optional.of(new BigDecimal(value.get()).setScale(2, RoundingMode.HALF_UP));
    } catch (NumberFormatException invalid) {
      return Optional.empty();
    }
  }

  static Optional<JsonNode> parseJson(ObjectMapper json, String body) {
    try {
      return Optional.of(json.readTree(body));
    } catch (RuntimeException malformed) {
      return Optional.empty();
    }
  }
}
