package com.paylink.biller.domain;

import static com.paylink.biller.domain.CatalogStore.Status.ACTIVE;

import com.paylink.biller.api.CatalogPort;
import com.paylink.biller.api.CatalogResolution;
import com.paylink.biller.api.CatalogResolution.Status;
import com.paylink.biller.api.ServiceIdentity;
import com.paylink.biller.domain.CatalogStore.Biller;
import com.paylink.biller.domain.CatalogStore.FieldType;
import com.paylink.biller.domain.CatalogStore.InputField;
import com.paylink.biller.domain.CatalogStore.ServiceDefinition;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class CatalogService implements CatalogPort {

  private final CatalogStore store;

  CatalogService(CatalogStore store) {
    this.store = store;
  }

  public List<Biller> activeBillers() {
    return store.activeBillers();
  }

  public List<ServiceDefinition> activeServices(String billerCode) {
    Biller biller =
        store
            .findBiller(CatalogRules.code(billerCode))
            .filter(candidate -> candidate.status() == ACTIVE)
            .orElseThrow(
                () ->
                    new CatalogException(
                        CatalogException.Code.NOT_FOUND, "Active biller not found"));
    return store.activeServices(biller.id());
  }

  @Override
  public CatalogResolution resolveActive(
      String billerCode, String serviceCode, Map<String, String> inputs) {
    String normalizedBillerCode;
    String normalizedServiceCode;
    try {
      normalizedBillerCode = CatalogRules.code(billerCode);
      normalizedServiceCode = CatalogRules.code(serviceCode);
    } catch (IllegalArgumentException invalidCode) {
      return rejected(Status.INVALID_INPUT);
    }
    ServiceDefinition service =
        store.findService(normalizedBillerCode, normalizedServiceCode).orElse(null);
    if (service == null) {
      return rejected(Status.NOT_FOUND);
    }
    if (service.biller().status() != ACTIVE || service.status() != ACTIVE) {
      return rejected(Status.INACTIVE);
    }
    try {
      return new CatalogResolution(
          Status.RESOLVED, Optional.of(identity(service)), normalizeInputs(service, inputs));
    } catch (IllegalArgumentException invalidInputs) {
      return rejected(Status.INVALID_INPUT);
    }
  }

  @Override
  public Optional<ServiceIdentity> findService(UUID serviceId) {
    return store.findService(serviceId).map(CatalogService::identity);
  }

  @Override
  public Optional<UUID> findBillerId(String billerCode) {
    try {
      return store.findBiller(CatalogRules.code(billerCode)).map(Biller::id);
    } catch (IllegalArgumentException invalidCode) {
      return Optional.empty();
    }
  }

  private static Map<String, String> normalizeInputs(
      ServiceDefinition service, Map<String, String> inputs) {
    if (inputs == null) {
      throw new IllegalArgumentException("Inputs are required");
    }
    Map<String, String> normalized = new HashMap<>();
    for (InputField field : service.fields()) {
      if (!field.required() && !inputs.containsKey(field.fieldCode())) {
        continue;
      }
      normalized.put(
          field.fieldCode(), normalizeValue(service, field, inputs.get(field.fieldCode())));
    }
    if (normalized.size() != inputs.size()) {
      throw new IllegalArgumentException("Unexpected service input fields");
    }
    return normalized;
  }

  private static String normalizeValue(ServiceDefinition service, InputField field, String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("A service input is missing");
    }
    String stripped = value.strip();
    if (field.validationPattern() != null
        && !Pattern.matches(field.validationPattern(), stripped)) {
      throw new IllegalArgumentException("A service input does not match its pattern");
    }
    if (field.dataType() == FieldType.DECIMAL) {
      BigDecimal amount = CatalogRules.amount(stripped, field.fieldCode());
      if (amount.compareTo(service.minAmount()) < 0 || amount.compareTo(service.maxAmount()) > 0) {
        throw new IllegalArgumentException("Amount is outside the service bounds");
      }
      return amount.toPlainString();
    }
    return stripped;
  }

  private static CatalogResolution rejected(Status status) {
    return new CatalogResolution(status, Optional.empty(), Map.of());
  }

  private static ServiceIdentity identity(ServiceDefinition service) {
    return new ServiceIdentity(
        service.biller().id(),
        service.id(),
        service.biller().code(),
        service.code(),
        service.minAmount(),
        service.maxAmount());
  }
}
