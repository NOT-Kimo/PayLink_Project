package com.paylink.fee.domain;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/** Service identity and bounds supplied by Catalog's public findService contract. */
@FunctionalInterface
public interface FeeRuleCatalog {
  Optional<Service> findService(UUID serviceId);

  record Service(
      UUID billerId, String billerCode, BigDecimal minimumAmount, BigDecimal maximumAmount) {}
}
