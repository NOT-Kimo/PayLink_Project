package com.paylink.biller.infrastructure;

import com.paylink.biller.domain.CatalogStore.FieldType;
import com.paylink.biller.domain.CatalogStore.InputField;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "service_input_fields")
class ServiceInputFieldEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "service_id", nullable = false)
  private BillerServiceEntity service;

  @Column(name = "field_code", nullable = false, length = 40)
  private String fieldCode;

  @Column(nullable = false, length = 120)
  private String label;

  @Enumerated(EnumType.STRING)
  @Column(name = "data_type", nullable = false, length = 16)
  private FieldType dataType;

  @Column(nullable = false)
  private boolean required;

  @Column(name = "validation_pattern", columnDefinition = "text")
  private String validationPattern;

  @Column(name = "display_order", nullable = false)
  private int displayOrder;

  protected ServiceInputFieldEntity() {}

  ServiceInputFieldEntity(BillerServiceEntity service, InputField field, int displayOrder) {
    this.service = service;
    fieldCode = field.fieldCode();
    apply(field, displayOrder);
  }

  String code() {
    return fieldCode;
  }

  void apply(InputField field, int order) {
    label = field.label();
    dataType = field.dataType();
    required = field.required();
    validationPattern = field.validationPattern();
    displayOrder = order;
  }

  InputField snapshot() {
    return new InputField(fieldCode, label, dataType, required, validationPattern);
  }
}
