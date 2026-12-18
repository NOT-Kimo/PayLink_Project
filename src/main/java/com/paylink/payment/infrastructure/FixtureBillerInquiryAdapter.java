package com.paylink.payment.infrastructure;

import com.paylink.payment.domain.BillerInquiryPort;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/**
 * Temporary fixture biller inquiry adapter used until Alaa's integration port lands. Returns the
 * configured bill amount for the seeded billers and nothing for unknown fixture inputs.
 */
class FixtureBillerInquiryAdapter implements BillerInquiryPort {

  private final BigDecimal billAmount;

  FixtureBillerInquiryAdapter(BigDecimal billAmount) {
    this.billAmount = Objects.requireNonNull(billAmount);
    if (billAmount.signum() <= 0) {
      throw new IllegalArgumentException("Fixture bill amount must be positive");
    }
  }

  @Override
  public Optional<QuotedBill> inquire(BillerInquiry inquiry) {
    return switch (inquiry.billerCode()) {
      case "ELECTROCO" ->
          Optional.ofNullable(inquiry.normalizedInputs().get("meter_number"))
              .map(meter -> new QuotedBill(billAmount, "EL-INV-" + meter));
      case "AQUACO" ->
          Optional.ofNullable(inquiry.normalizedInputs().get("customer_number"))
              .map(customer -> new QuotedBill(billAmount, "AQ-INV-" + customer));
      case "TOPUPNET" ->
          topUpAmount(inquiry).map(amount -> new QuotedBill(amount, "TU-INV-FIXTURE"));
      default -> Optional.empty();
    };
  }

  private static Optional<BigDecimal> topUpAmount(BillerInquiry inquiry) {
    String value = inquiry.normalizedInputs().get("topup_amount");
    if (value == null) {
      return Optional.empty();
    }
    try {
      return Optional.of(new BigDecimal(value));
    } catch (NumberFormatException invalid) {
      return Optional.empty();
    }
  }
}
