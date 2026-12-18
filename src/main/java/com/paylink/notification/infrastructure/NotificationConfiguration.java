package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.notification.domain.NotificationDelivery;
import com.paylink.notification.domain.NotificationTransport;
import com.paylink.notification.domain.PaymentOutcomeTemplates;
import com.paylink.wallet.api.AccountAccessPort;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the notification retry policy and prototype transports. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotificationProperties.class)
class NotificationConfiguration {

  @Bean
  NotificationDelivery notificationDelivery(NotificationProperties properties) {
    Map<NotificationChannel, NotificationTransport> transports =
        Map.of(
            NotificationChannel.SMS,
                new MockNotificationTransport(
                    NotificationChannel.SMS, properties.simulatedSmsFailures()),
            NotificationChannel.EMAIL, new MockNotificationTransport(NotificationChannel.EMAIL, 0),
            NotificationChannel.PUSH, new MockNotificationTransport(NotificationChannel.PUSH, 0));
    return new NotificationDelivery(transports, properties.retryCount(), properties.retryDelay());
  }

  @Bean
  NotificationContactDirectory notificationContactDirectory(AccountAccessPort accounts) {
    return new AccountAccessNotificationContacts(accounts);
  }

  @Bean
  PaymentOutcomeTemplates paymentOutcomeTemplates() {
    return new PaymentOutcomeTemplates();
  }
}
