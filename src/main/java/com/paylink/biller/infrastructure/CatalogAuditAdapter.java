package com.paylink.biller.infrastructure;

import com.paylink.biller.domain.CatalogAudit;
import com.paylink.biller.domain.CatalogStore.Biller;
import com.paylink.biller.domain.CatalogStore.CatalogEntry;
import com.paylink.biller.domain.CatalogStore.InputField;
import com.paylink.biller.domain.CatalogStore.ServiceDefinition;
import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class CatalogAuditAdapter implements CatalogAudit {

  private final AuditPort audit;
  private final Clock clock;

  CatalogAuditAdapter(AuditPort audit, Optional<Clock> clock) {
    this.audit = audit;
    this.clock = clock.orElseGet(Clock::systemUTC);
  }

  @Override
  public void append(Change change) {
    CatalogEntry after = change.after();
    audit.append(
        new AuditEvent(
            "ADMIN",
            Optional.ofNullable(change.actor().accountId()),
            change.action().name(),
            subjectType(after),
            after.id(),
            Optional.empty(),
            Optional.ofNullable(change.actor().reason()),
            Optional.ofNullable(change.actor().correlationId()),
            redactedChanges(change),
            Instant.now(clock)));
  }

  private static String subjectType(CatalogEntry entry) {
    return switch (entry) {
      case Biller biller -> "BILLER";
      case ServiceDefinition service -> "BILLER_SERVICE";
    };
  }

  private static Map<String, Object> redactedChanges(Change change) {
    Map<String, Object> changes = new LinkedHashMap<>();
    if (change.before() != null) {
      changes.put("before", snapshot(change.before()));
    }
    changes.put("after", snapshot(change.after()));
    return changes;
  }

  private static Map<String, Object> snapshot(CatalogEntry entry) {
    return switch (entry) {
      case Biller biller -> billerSnapshot(biller);
      case ServiceDefinition service -> serviceSnapshot(service);
    };
  }

  private static Map<String, Object> billerSnapshot(Biller biller) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("code", biller.code());
    snapshot.put("name", biller.name());
    snapshot.put("integrationKey", biller.integrationKey());
    snapshot.put("status", biller.status().name());
    return snapshot;
  }

  private static Map<String, Object> serviceSnapshot(ServiceDefinition service) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("billerCode", service.biller().code());
    snapshot.put("code", service.code());
    snapshot.put("name", service.name());
    snapshot.put("category", service.category());
    snapshot.put("inquirySupported", service.inquirySupported());
    snapshot.put("currency", service.currency());
    snapshot.put("minAmount", service.minAmount().toPlainString());
    snapshot.put("maxAmount", service.maxAmount().toPlainString());
    snapshot.put("status", service.status().name());
    snapshot.put("fields", fieldSnapshots(service.fields()));
    return snapshot;
  }

  private static List<Map<String, Object>> fieldSnapshots(List<InputField> fields) {
    List<Map<String, Object>> snapshots = new ArrayList<>();
    for (InputField field : fields) {
      Map<String, Object> snapshot = new LinkedHashMap<>();
      snapshot.put("fieldCode", field.fieldCode());
      snapshot.put("label", field.label());
      snapshot.put("dataType", field.dataType().name());
      snapshot.put("required", field.required());
      snapshot.put("validationPattern", field.validationPattern());
      snapshots.add(snapshot);
    }
    return snapshots;
  }
}
