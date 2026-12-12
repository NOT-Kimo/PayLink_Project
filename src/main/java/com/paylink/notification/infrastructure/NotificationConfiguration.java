package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.NotificationDelivery;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the notification retry policy and prototype transports. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotificationProperties.class)
class NotificationConfiguration {

  @Bean
  NotificationDelivery notificationDelivery(NotificationProperties properties) {
    throw new UnsupportedOperationException("Notification wiring is not implemented");
  }
}
