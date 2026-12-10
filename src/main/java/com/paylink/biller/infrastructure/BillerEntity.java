package com.paylink.biller.infrastructure;

import com.paylink.biller.domain.CatalogStore.Biller;
import com.paylink.biller.domain.CatalogStore.Status;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "billers")
class BillerEntity {
  @Id private UUID id;

  @Column(nullable = false, length = 40)
  private String code;

  @Column(nullable = false, length = 120)
  private String name;

  @Column(name = "integration_key", nullable = false, length = 80)
  private String integrationKey;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Status status;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected BillerEntity() {}

  BillerEntity(Biller biller) {
    id = biller.id();
    code = biller.code();
    integrationKey = biller.integrationKey();
    apply(biller);
  }

  void apply(Biller biller) {
    name = biller.name();
    status = biller.status();
    updatedAt = Instant.now();
  }

  Biller snapshot() {
    return new Biller(id, code, name, integrationKey, status);
  }
}
