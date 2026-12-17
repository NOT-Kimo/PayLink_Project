package com.paylink.biller.api;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface CatalogPort {
  CatalogResolution resolveActive(
      String billerCode, String serviceCode, Map<String, String> inputs);

  Optional<ServiceIdentity> findService(UUID serviceId);

  Optional<UUID> findBillerId(String billerCode);
}
