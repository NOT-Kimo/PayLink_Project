package com.paylink.integration.api;

import com.paylink.integration.domain.TopUpCallbackService;
import com.paylink.integration.domain.TopUpCallbackService.Command;
import com.paylink.integration.domain.TopUpCallbackService.Result;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping(path = "/api/v1/callbacks/topupnet", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnProperty(name = "paylink.integration.callbacks.enabled", havingValue = "true")
class TopUpNetCallbackController {

  private static final String TOKEN_HEADER = "X-Mock-Callback-Token";
  private static final int MAX_BODY_BYTES = 8192;

  private final TopUpCallbackService callbacks;
  private final ObjectMapper json;
  private final byte[] expectedToken;

  TopUpNetCallbackController(
      TopUpCallbackService callbacks,
      ObjectMapper json,
      @Value("${paylink.integration.callbacks.topupnet-token:}") String token) {
    if (token == null || token.isBlank()) {
      throw new IllegalStateException(
          "paylink.integration.callbacks.topupnet-token is required when callbacks are enabled");
    }
    this.callbacks = callbacks;
    this.json = json;
    this.expectedToken = token.getBytes(StandardCharsets.UTF_8);
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<Object> callback(
      @RequestHeader(value = TOKEN_HEADER, required = false) String token,
      HttpServletRequest request) {
    if (!tokenMatches(token)) {
      return error(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "A valid callback token is required");
    }
    JsonNode body = readBody(request);
    Result result =
        callbacks.handle(
            new Command(
                optionalText(body, "eventId"),
                optionalText(body, "reference"),
                optionalText(body, "status"),
                optionalText(body, "providerRef"),
                optionalText(body, "reasonCode")));
    return switch (result.disposition()) {
      case PROCESSED ->
          ResponseEntity.ok(
              new CallbackResponse(result.eventId(), "PROCESSED", result.result().name()));
      case DUPLICATE ->
          ResponseEntity.ok(
              new CallbackResponse(result.eventId(), "DUPLICATE", result.result().name()));
      case UNKNOWN -> error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Payment reference was not found");
      case CONFLICT ->
          error(
              HttpStatus.CONFLICT,
              "CALLBACK_CONFLICT",
              "Payment is already in a conflicting final state");
      case EVENT_CONFLICT ->
          error(
              HttpStatus.CONFLICT,
              "CALLBACK_EVENT_CONFLICT",
              "Callback event id was reused with a different payload");
    };
  }

  private JsonNode readBody(HttpServletRequest request) {
    try {
      byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
      if (bytes.length > MAX_BODY_BYTES) {
        throw new IllegalArgumentException("Callback payload is too large");
      }
      JsonNode body = json.readTree(bytes);
      if (body == null || !body.isObject()) {
        throw new IllegalArgumentException("Callback payload must be a JSON object");
      }
      return body;
    } catch (IOException | RuntimeException invalid) {
      if (invalid instanceof IllegalArgumentException illegal) {
        throw illegal;
      }
      throw new IllegalArgumentException("Callback payload is invalid", invalid);
    }
  }

  private static String optionalText(JsonNode body, String field) {
    JsonNode value = body.get(field);
    if (value == null || value.isNull()) {
      return null;
    }
    if (!value.isString()) {
      throw new IllegalArgumentException(field + " must be a string");
    }
    return value.asString();
  }

  private boolean tokenMatches(String token) {
    return token != null
        && MessageDigest.isEqual(expectedToken, token.getBytes(StandardCharsets.UTF_8));
  }

  private static ResponseEntity<Object> error(HttpStatus status, String code, String message) {
    return ResponseEntity.status(status).body(new ErrorBody(code, message));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<ErrorBody> invalidPayload(IllegalArgumentException exception) {
    String message =
        exception.getMessage() == null || exception.getMessage().isBlank()
            ? "Invalid callback payload"
            : exception.getMessage();
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", message));
  }

  record CallbackResponse(String eventId, String processingStatus, String result) {}

  record ErrorBody(String code, String message) {}
}
