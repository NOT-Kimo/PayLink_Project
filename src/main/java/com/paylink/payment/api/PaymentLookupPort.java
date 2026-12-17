package com.paylink.payment.api;

import java.time.LocalDate;
import java.util.List;

/** Read model used by reconciliation to compare one biller/day of payments. */
public interface PaymentLookupPort {
  List<PaymentSnapshot> listForSettlement(String billerCode, LocalDate settlementDate);
}
