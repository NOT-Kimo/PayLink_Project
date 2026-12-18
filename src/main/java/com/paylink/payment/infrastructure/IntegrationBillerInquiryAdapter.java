package com.paylink.payment.infrastructure;

import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerPort;
import com.paylink.payment.domain.BillerInquiryPort;
import java.util.Optional;

/** Production bill inquiry adapter that delegates to the registered biller integration adapters. */
class IntegrationBillerInquiryAdapter implements BillerInquiryPort {

  private final BillerPort billers;

  IntegrationBillerInquiryAdapter(BillerPort billers) {
    this.billers = billers;
  }

  @Override
  public Optional<QuotedBill> inquire(BillerInquiry inquiry) {
    BillerInquiryResult result =
        billers.inquire(
            new com.paylink.integration.api.BillerInquiry(
                inquiry.billerCode(), inquiry.serviceCode(), inquiry.normalizedInputs()));
    if (result.outcome() != BillerOutcome.CONFIRMED || result.billAmount().isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        new QuotedBill(result.billAmount().get(), result.billerReference().orElse(null)));
  }
}
