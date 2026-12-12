package com.paylink.wallet.api;

import java.util.Objects;
import java.util.UUID;

public record FinancialSubject(String subjectType, UUID subjectId) {

  public FinancialSubject {
    Objects.requireNonNull(subjectType);
    Objects.requireNonNull(subjectId);
  }
}
