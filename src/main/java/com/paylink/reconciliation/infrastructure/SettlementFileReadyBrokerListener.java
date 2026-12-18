package com.paylink.reconciliation.infrastructure;

import com.paylink.biller.api.CatalogPort;
import com.paylink.reconciliation.domain.SettlementFileStatus;
import com.paylink.reconciliation.domain.SettlementStore;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Stage B reconciliation intake for SettlementFileReady.v1. The file, records and discrepancies
 * were already committed in the import transaction; this listener validates the event against the
 * stored file and acknowledges idempotently (replays have no additional effect).
 */
final class SettlementFileReadyBrokerListener {

  private static final Logger log =
      LoggerFactory.getLogger(SettlementFileReadyBrokerListener.class);

  private final SettlementStore store;
  private final CatalogPort catalog;
  private final ObjectMapper json;

  SettlementFileReadyBrokerListener(SettlementStore store, CatalogPort catalog, ObjectMapper json) {
    this.store = Objects.requireNonNull(store, "store");
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.json = Objects.requireNonNull(json, "json");
  }

  @RabbitListener(queues = ReconciliationBrokerConfiguration.RECONCILIATION_QUEUE)
  public void onMessage(String body) {
    ReadyFile event = parse(body);
    UUID billerId =
        catalog
            .findBillerId(event.billerCode())
            .orElseThrow(() -> reject("Unknown biller " + event.billerCode()));
    SettlementStore.StoredFile file =
        store
            .findFileById(event.fileId())
            .orElseThrow(() -> reject("Settlement file not found: " + event.fileId()));
    if (!file.billerId().equals(billerId)
        || !file.settlementDate().equals(event.settlementDate())
        || file.status() != SettlementFileStatus.PROCESSED) {
      throw reject("Settlement file does not match the event");
    }
    log.info(
        "SettlementFileReady processed: fileId={} biller={} settlementDate={}",
        event.fileId(),
        event.billerCode(),
        event.settlementDate());
  }

  private ReadyFile parse(String body) {
    JsonNode root;
    try {
      root = json.readTree(body);
    } catch (RuntimeException malformed) {
      throw reject("SettlementFileReady envelope is not valid JSON", malformed);
    }
    if (root == null || !root.isObject()) {
      throw reject("SettlementFileReady envelope must be a JSON object");
    }
    if (!"SettlementFileReady".equals(text(root, "type"))
        || root.path("schemaVersion").asInt(-1) != 1) {
      throw reject("Unsupported SettlementFileReady envelope type or schema version");
    }
    try {
      requiredText(root, "eventId");
      Instant.parse(requiredText(root, "occurredAt"));
      requiredText(root, "correlationId");
    } catch (AmqpRejectAndDontRequeueException poison) {
      throw poison;
    } catch (RuntimeException invalid) {
      throw reject("SettlementFileReady envelope fields are invalid", invalid);
    }
    JsonNode payload = root.path("payload");
    if (!payload.isObject()) {
      throw reject("SettlementFileReady payload is missing");
    }
    try {
      return new ReadyFile(
          UUID.fromString(requiredText(payload, "fileId")),
          requiredText(payload, "billerCode"),
          LocalDate.parse(requiredText(payload, "settlementDate")));
    } catch (AmqpRejectAndDontRequeueException poison) {
      throw poison;
    } catch (RuntimeException invalid) {
      throw reject("SettlementFileReady payload is invalid", invalid);
    }
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || !value.isString() ? null : value.asString();
  }

  private static String requiredText(JsonNode node, String field) {
    String value = text(node, field);
    if (value == null || value.isBlank()) {
      throw reject("SettlementFileReady field '" + field + "' is required");
    }
    return value;
  }

  private static AmqpRejectAndDontRequeueException reject(String message) {
    return new AmqpRejectAndDontRequeueException(message);
  }

  private static AmqpRejectAndDontRequeueException reject(String message, Throwable cause) {
    return new AmqpRejectAndDontRequeueException(message, cause);
  }

  private record ReadyFile(UUID fileId, String billerCode, LocalDate settlementDate) {}
}
