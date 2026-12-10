package com.paylink.biller.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CatalogStore {
  List<Biller> activeBillers();

  Optional<Biller> findBiller(String code);

  Optional<Biller> lockBiller(String code);

  List<ServiceDefinition> activeServices(UUID billerId);

  Optional<ServiceDefinition> findService(String billerCode, String serviceCode);

  Optional<ServiceDefinition> findService(UUID serviceId);

  void insert(Biller biller);

  void update(Biller biller);

  void insert(ServiceDefinition service);

  void update(ServiceDefinition service);

  enum Status {
    ACTIVE,
    DISABLED
  }

  enum FieldType {
    STRING,
    DECIMAL
  }

  sealed interface CatalogEntry permits Biller, ServiceDefinition {
    UUID id();
  }

  record Biller(UUID id, String code, String name, String integrationKey, Status status)
      implements CatalogEntry {}

  record ServiceDefinition(
      UUID id,
      Biller biller,
      String code,
      String name,
      String category,
      boolean inquirySupported,
      String currency,
      BigDecimal minAmount,
      BigDecimal maxAmount,
      Status status,
      List<InputField> fields)
      implements CatalogEntry {
    public ServiceDefinition {
      fields = List.copyOf(fields);
    }
  }

  record InputField(
      String fieldCode,
      String label,
      FieldType dataType,
      boolean required,
      String validationPattern) {}
}
