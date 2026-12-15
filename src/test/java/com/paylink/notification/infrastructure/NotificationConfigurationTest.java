package com.paylink.notification.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.paylink.notification.domain.NotificationDelivery;
import com.paylink.wallet.api.AccountAccessPort;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class NotificationConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(NotificationConfiguration.class)
          .withBean(AccountAccessPort.class, () -> mock(AccountAccessPort.class))
          .withPropertyValues(
              "paylink.notifications.retry-count=2", "paylink.notifications.retry-delay=30s");

  @Test
  void bindsRetrySettingsAndCreatesDelivery() {
    runner.run(
        context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(NotificationDelivery.class);
          NotificationProperties properties = context.getBean(NotificationProperties.class);
          assertThat(properties.retryCount()).isEqualTo(2);
          assertThat(properties.retryDelay()).isEqualTo(Duration.ofSeconds(30));
          assertThat(properties.pollInterval()).isEqualTo(Duration.ofSeconds(30));
        });
  }

  @Test
  void rejectsANegativeRetryCount() {
    runner
        .withPropertyValues("paylink.notifications.retry-count=-1")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .hasRootCauseMessage("paylink.notifications.retry-count cannot be negative");
            });
  }

  @Test
  void rejectsANegativeRetryDelay() {
    runner
        .withPropertyValues("paylink.notifications.retry-delay=-1s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .hasRootCauseMessage("paylink.notifications.retry-delay cannot be negative");
            });
  }

  @Test
  void rejectsANonPositivePollInterval() {
    runner
        .withPropertyValues("paylink.notifications.poll-interval=0s")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .hasRootCauseMessage("paylink.notifications.poll-interval must be positive");
            });
  }
}
