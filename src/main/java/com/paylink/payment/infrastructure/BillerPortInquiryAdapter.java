package com.paylink.payment.infrastructure;

import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerPort;
import com.paylink.payment.domain.BillerInquiryPort;
import java.util.Objects;
import java.util.Optional;

/** Delegates bill inquiries to the integration module's normalized biller port. */
class BillerPortInquiryAdapter implements BillerInquiryPort {

  private final BillerPort billers;

  BillerPortInquiryAdapter(BillerPort billers) {
    this.billers = Objects.requireNonNull(billers);
  }

  @Override
  public Optional<QuotedBill> inquire(BillerInquiryPort.BillerInquiry inquiry) {
    BillerInquiryResult result =
        billers.inquire(
            new com.paylink.integration.api.BillerInquiry(
                inquiry.billerCode(), inquiry.serviceCode(), inquiry.normalizedInputs()));
    if (result == null || result.outcome() != BillerOutcome.CONFIRMED) {
      return Optional.empty();
    }
    return result
        .billAmount()
        .map(amount -> new QuotedBill(amount, result.billerReference().orElse(null)));
  }
}
