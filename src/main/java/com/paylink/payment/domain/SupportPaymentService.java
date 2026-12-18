package com.paylink.payment.domain;

import com.paylink.notification.api.NotificationReadPort;
import com.paylink.notification.api.NotificationReadPort.NotificationSummary;
import com.paylink.payment.domain.PaymentStatusService.PaymentNotFoundException;
import com.paylink.payment.domain.PaymentStore.SupportPayment;
import com.paylink.wallet.api.JournalSummary;
import com.paylink.wallet.api.WalletPort;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the Support read view for one payment by joining the payment snapshot and its history
 * (this module's store) with the wallet ledger journals and the notification delivery history, each
 * read through its own module's public port.
 */
public class SupportPaymentService {

  private final PaymentStore payments;
  private final WalletPort wallets;
  private final NotificationReadPort notifications;

  public SupportPaymentService(
      PaymentStore payments, WalletPort wallets, NotificationReadPort notifications) {
    this.payments = Objects.requireNonNull(payments, "payments");
    this.wallets = Objects.requireNonNull(wallets, "wallets");
    this.notifications = Objects.requireNonNull(notifications, "notifications");
  }

  @Transactional(readOnly = true)
  public SupportPaymentView read(String reference) {
    if (reference == null || reference.isBlank()) {
      throw new PaymentNotFoundException();
    }
    SupportPayment payment =
        payments.findSupportPayment(reference).orElseThrow(PaymentNotFoundException::new);
    return new SupportPaymentView(
        payment,
        List.copyOf(wallets.ledgerByPayment(payment.id())),
        List.copyOf(notifications.byPayment(payment.reference())));
  }

  /** The joined view: payment snapshot, wallet journals in posting order, notifications. */
  public record SupportPaymentView(
      SupportPayment payment,
      List<JournalSummary> journals,
      List<NotificationSummary> notifications) {}
}
