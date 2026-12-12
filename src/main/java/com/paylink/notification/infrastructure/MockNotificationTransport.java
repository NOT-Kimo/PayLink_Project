package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.DeliveryResult;
import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationTransport;
import com.paylink.notification.domain.RenderedNotification;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Prototype transport. Every attempt is recorded and logged as SIMULATED; a configurable number of
 * initial attempts fails so outage and recovery can be exercised without a real provider.
 */
public final class MockNotificationTransport implements NotificationTransport {

  private static final Logger log = LoggerFactory.getLogger(MockNotificationTransport.class);

  private final NotificationChannel channel;
  private final int failuresBeforeSuccess;
  private final List<MockDelivery> deliveries = new ArrayList<>();
  private int attempts;

  public MockNotificationTransport(NotificationChannel channel, int failuresBeforeSuccess) {
    this.channel = Objects.requireNonNull(channel, "A notification channel is required");
    if (failuresBeforeSuccess < 0) {
      throw new IllegalArgumentException("Simulated failures cannot be negative");
    }
    this.failuresBeforeSuccess = failuresBeforeSuccess;
  }

  @Override
  public DeliveryResult send(String destination, RenderedNotification content) {
    Objects.requireNonNull(destination, "A destination is required");
    Objects.requireNonNull(content, "Rendered content is required");
    attempts++;
    DeliveryResult result =
        attempts <= failuresBeforeSuccess
            ? DeliveryResult.failed("SIMULATED_" + channel.name() + "_OUTAGE")
            : DeliveryResult.sent();
    deliveries.add(new MockDelivery(destination, content, result));
    log.info(
        "SIMULATED {} delivery attempt {} to {}: {}",
        channel,
        attempts,
        destination,
        result.delivered() ? "delivered" : result.errorCode());
    return result;
  }

  public List<MockDelivery> deliveries() {
    return List.copyOf(deliveries);
  }
}
