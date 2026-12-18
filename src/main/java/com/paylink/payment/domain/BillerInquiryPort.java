package com.paylink.payment.domain;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Consumer port for asking a biller for the amount owed; replaced by the integration adapter when
 * it lands.
 */
public interface BillerInquiryPort {

  Optional<QuotedBill> inquire(BillerInquiry inquiry);

  record BillerInquiry(
      String billerCode, String serviceCode, Map<String, String> normalizedInputs) {
    public BillerInquiry {
      Objects.requireNonNull(billerCode);
      Objects.requireNonNull(serviceCode);
      normalizedInputs = Map.copyOf(normalizedInputs);
    }
  }

  record QuotedBill(BigDecimal billAmount, String billerReference) {
    public QuotedBill {
      Objects.requireNonNull(billAmount);
    }
  }
}
