package com.paylink.notification.domain;

import java.util.List;

/** Creates the SMS and push notifications for one final payment outcome. */
public final class PaymentOutcomeNotifier {

  private final PaymentOutcomeTemplates templates;
  private final NotificationContactDirectory contacts;
  private final NotificationStore store;

  public PaymentOutcomeNotifier(
      PaymentOutcomeTemplates templates,
      NotificationContactDirectory contacts,
      NotificationStore store) {
    this.templates = templates;
    this.contacts = contacts;
    this.store = store;
  }

  public List<Notification> notify(PaymentOutcomeEvent event) {
    throw new UnsupportedOperationException("Payment outcome notifications are not implemented");
  }
}
