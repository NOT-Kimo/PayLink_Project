package com.paylink.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface BillInquiryStore {

  void saveQuoted(BillInquiry inquiry);

  Optional<BillInquiry> findQuoted(UUID id);

  record BillInquiry(
      UUID id,
      UUID customerAccountId,
      UUID initiatedByAccountId,
      UUID serviceId,
      Map<String, String> inputValues,
      String billerReference,
      BigDecimal billAmount,
      BigDecimal feeAmount,
      BigDecimal totalAmount,
      Instant expiresAt,
      Instant createdAt) {}
}
