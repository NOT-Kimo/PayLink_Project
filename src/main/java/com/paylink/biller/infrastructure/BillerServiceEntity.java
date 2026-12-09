package com.paylink.biller.infrastructure;

import com.paylink.biller.domain.CatalogStore.InputField;
import com.paylink.biller.domain.CatalogStore.ServiceDefinition;
import com.paylink.biller.domain.CatalogStore.Status;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "biller_services")
class BillerServiceEntity {
  @Id private UUID id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "biller_id", nullable = false)
  private BillerEntity biller;

  @Column(nullable = false, length = 40)
  private String code;

  @Column(nullable = false, length = 120)
  private String name;

  @Column(nullable = false, length = 24)
  private String category;

  @Column(name = "inquiry_supported", nullable = false)
  private boolean inquirySupported;

  @JdbcTypeCode(SqlTypes.CHAR)
  @Column(nullable = false, length = 3)
  private String currency;

  @Column(name = "min_amount", nullable = false, precision = 19, scale = 2)
  private BigDecimal minAmount;

  @Column(name = "max_amount", nullable = false, precision = 19, scale = 2)
  private BigDecimal maxAmount;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Status status;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @OneToMany(mappedBy = "service", cascade = CascadeType.ALL, orphanRemoval = true)
  @OrderBy("displayOrder ASC, fieldCode ASC")
  private List<ServiceInputFieldEntity> fields = new ArrayList<>();

  protected BillerServiceEntity() {}

  BillerServiceEntity(BillerEntity biller, ServiceDefinition definition) {
    id = definition.id();
    this.biller = biller;
    code = definition.code();
    apply(definition);
  }

  void apply(ServiceDefinition definition) {
    name = definition.name();
    category = definition.category();
    inquirySupported = definition.inquirySupported();
    currency = definition.currency();
    minAmount = definition.minAmount();
    maxAmount = definition.maxAmount();
    status = definition.status();
    updatedAt = Instant.now();
    replaceFields(definition.fields());
  }

  private void replaceFields(List<InputField> definitions) {
    Map<String, ServiceInputFieldEntity> existingByCode = new HashMap<>();
    fields.forEach(field -> existingByCode.put(field.code(), field));
    for (int index = 0; index < definitions.size(); index++) {
      InputField definition = definitions.get(index);
      ServiceInputFieldEntity existing = existingByCode.remove(definition.fieldCode());
      if (existing == null) {
        fields.add(new ServiceInputFieldEntity(this, definition, index));
      } else {
        existing.apply(definition, index);
      }
    }
    fields.removeAll(existingByCode.values());
  }

  ServiceDefinition snapshot() {
    return new ServiceDefinition(
        id,
        biller.snapshot(),
        code,
        name,
        category,
        inquirySupported,
        currency,
        minAmount,
        maxAmount,
        status,
        fields.stream().map(ServiceInputFieldEntity::snapshot).toList());
  }
}
