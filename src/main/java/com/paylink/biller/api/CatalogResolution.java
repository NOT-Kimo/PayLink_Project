package com.paylink.biller.api;

import java.util.Map;
import java.util.Optional;

public record CatalogResolution(
    Status status, Optional<ServiceIdentity> service, Map<String, String> normalizedInputs) {
  public CatalogResolution {
    normalizedInputs = Map.copyOf(normalizedInputs);
  }

  public enum Status {
    RESOLVED,
    NOT_FOUND,
    INACTIVE,
    INVALID_INPUT
  }
}
