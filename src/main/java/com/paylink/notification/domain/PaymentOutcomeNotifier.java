package com.paylink.notification.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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
    Objects.requireNonNull(event, "A payment outcome event is required");
    Optional<NotificationContact> recipient = contacts.findContact(event.recipientAccountId());
    if (recipient.isEmpty()) {
      return List.of();
    }
    NotificationContact contact = recipient.get();
    List<Notification> created = new ArrayList<>(2);
    create(event, NotificationChannel.SMS, contact.phone(), created);
    create(event, NotificationChannel.PUSH, contact.pushToken(), created);
    return List.copyOf(created);
  }

  private void create(
      PaymentOutcomeEvent event,
      NotificationChannel channel,
      String destination,
      List<Notification> created) {
    if (destination == null || destination.isBlank()) {
      return;
    }
    String eventKey = eventKey(event);
    if (store.find(eventKey, event.recipientAccountId(), channel).isPresent()) {
      return;
    }
    RenderedNotification content =
        templates.render(
            channel, event.outcome(), event.billerCode(), event.billAmount(), event.message());
    Notification notification =
        Notification.pending(
            eventKey,
            event.recipientAccountId(),
            templates.templateCode(channel, event.outcome()),
            event.paymentReference(),
            channel,
            destination,
            content);
    if (store.create(notification)) {
      created.add(notification);
    }
  }

  private static String eventKey(PaymentOutcomeEvent event) {
    return "payment.outcome.v1:" + event.eventId();
  }
}
