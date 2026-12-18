package com.paylink.notification.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationContact;
import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.notification.domain.NotificationStore;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import com.paylink.notification.domain.PaymentOutcomeTemplates;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import tools.jackson.databind.ObjectMapper;

/** Envelope mapping for the Stage B broker consumer (Z3 prep, gated off by default). */
class PaymentOutcomeBrokerListenerTest {

  private static final UUID EVENT_ID = new UUID(0, 0x101);
  private static final UUID RECIPIENT = new UUID(0, 1);

  private final List<Notification> created = new ArrayList<>();
  private final NotificationStore store = mock(NotificationStore.class);
  private final PaymentOutcomeBrokerListener listener;

  PaymentOutcomeBrokerListenerTest() {
    NotificationContactDirectory contacts = mock(NotificationContactDirectory.class);
    when(contacts.findContact(RECIPIENT))
        .thenReturn(Optional.of(new NotificationContact(RECIPIENT, "01000000001", "push-token-1")));
    when(store.find(any(), any(), any())).thenReturn(Optional.empty());
    when(store.create(any()))
        .thenAnswer(
            invocation -> {
              created.add(invocation.getArgument(0));
              return true;
            });
    var notifier = new PaymentOutcomeNotifier(new PaymentOutcomeTemplates(), contacts, store);
    this.listener = new PaymentOutcomeBrokerListener(notifier, new ObjectMapper());
  }

  @Test
  void completedEnvelopeCreatesSmsAndPushNotifications() {
    listener.onMessage(
        envelope(
            """
            "paymentReference":"PL-DEMO-0001","recipientAccountId":"%s",\
            "billerCode":"ELECTROCO","billAmount":"350.00","outcome":"COMPLETED"\
            """
                .formatted(RECIPIENT)));

    assertThat(created).hasSize(2);
    assertThat(created)
        .extracting(Notification::channel)
        .containsExactly(NotificationChannel.SMS, NotificationChannel.PUSH);
    assertThat(created)
        .allSatisfy(
            notification -> {
              assertThat(notification.eventKey()).isEqualTo("payment.outcome.v1:" + EVENT_ID);
              assertThat(notification.recipientAccountId()).isEqualTo(RECIPIENT);
              assertThat(notification.paymentReference()).isEqualTo("PL-DEMO-0001");
            });
    assertThat(created.get(0).destination()).isEqualTo("01000000001");
    assertThat(created.get(1).destination()).isEqualTo("push-token-1");
  }

  @Test
  void failedEnvelopePassesReasonIntoRenderedContent() {
    listener.onMessage(
        envelope(
            """
            "paymentReference":"PL-DEMO-0002","recipientAccountId":"%s",\
            "billerCode":"AQUACO","billAmount":"350.00","outcome":"FAILED",\
            "reasonCode":"AMOUNT_EXCEEDS_BILL","message":"Payment exceeds the bill amount."\
            """
                .formatted(RECIPIENT)));

    assertThat(created).isNotEmpty();
    assertThat(created.get(0).content().body()).contains("Payment exceeds the bill amount.");
  }

  @Test
  void malformedJsonIsRejectedWithoutNotifying() {
    assertThatThrownBy(() -> listener.onMessage("not-json"))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verify(store, never()).create(any());
  }

  @Test
  void wrongSchemaVersionIsRejectedWithoutNotifying() {
    String json =
        envelope("\"outcome\":\"COMPLETED\"").replace("\"schemaVersion\":1", "\"schemaVersion\":2");
    assertThatThrownBy(() -> listener.onMessage(json))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verify(store, never()).create(any());
  }

  @Test
  void missingRecipientIsRejectedWithoutNotifying() {
    String json =
        envelope(
            """
            "paymentReference":"PL-DEMO-0003","billerCode":"ELECTROCO",\
            "billAmount":"350.00","outcome":"COMPLETED"\
            """);
    assertThatThrownBy(() -> listener.onMessage(json))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verify(store, never()).create(any());
  }

  @Test
  void replayCreatesNoSecondStoreEntry() {
    String json =
        envelope(
            """
            "paymentReference":"PL-DEMO-0001","recipientAccountId":"%s",\
            "billerCode":"ELECTROCO","billAmount":"350.00","outcome":"COMPLETED"\
            """
                .formatted(RECIPIENT));
    listener.onMessage(json);
    // Second delivery finds the existing rows through the store contract.
    when(store.find(any(), any(), any()))
        .thenAnswer(
            invocation -> {
              String eventKey = invocation.getArgument(0);
              var channel = invocation.<NotificationChannel>getArgument(2);
              return created.stream()
                  .filter(
                      notification ->
                          notification.eventKey().equals(eventKey)
                              && notification.channel() == channel)
                  .findFirst();
            });
    int before = created.size();
    listener.onMessage(json);
    assertThat(created).hasSize(before);
  }

  private static String envelope(String payloadFields) {
    return """
        {"eventId":"%s","type":"PaymentOutcome","schemaVersion":1,\
        "occurredAt":"2026-12-08T14:00:00Z","correlationId":"demo-correlation",\
        "payload":{%s}}\
        """
        .formatted(EVENT_ID, payloadFields);
  }
}
