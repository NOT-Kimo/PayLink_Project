package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.notification.domain.NotificationDelivery;
import com.paylink.notification.domain.NotificationScheduler;
import com.paylink.notification.domain.NotificationStore;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import com.paylink.notification.domain.PaymentOutcomeTemplates;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Persistence, scheduling, and conditional Stage A intake for payment-outcome notifications. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class NotificationPersistenceConfiguration {

  @Bean
  JpaNotificationStore notificationStore(EntityManager entityManager) {
    return new JpaNotificationStore(entityManager);
  }

  @Bean
  NotificationScheduler notificationScheduler(
      NotificationStore store, NotificationDelivery delivery) {
    return new NotificationScheduler(store, delivery);
  }

  @Bean
  NotificationPoller notificationPoller(
      NotificationScheduler scheduler, ObjectProvider<Clock> clock) {
    return new NotificationPoller(scheduler, clock.getIfAvailable(Clock::systemUTC));
  }

  @Bean
  PaymentOutcomeNotifier paymentOutcomeNotifier(
      NotificationStore store,
      NotificationContactDirectory contacts,
      PaymentOutcomeTemplates templates) {
    return new PaymentOutcomeNotifier(templates, contacts, store);
  }

  @Bean
  @ConditionalOnProperty(
      name = "paylink.notifications.broker-enabled",
      havingValue = "false",
      matchIfMissing = true)
  PaymentOutcomeListener paymentOutcomeListener(PaymentOutcomeNotifier notifier) {
    return new PaymentOutcomeListener(notifier);
  }

  @Bean
  @ConditionalOnProperty(
      name = "paylink.notifications.broker-enabled",
      havingValue = "false",
      matchIfMissing = true)
  PaymentOutcomeEventAdapter paymentOutcomeEventAdapter(PaymentOutcomeNotifier notifier) {
    return new PaymentOutcomeEventAdapter(notifier);
  }
}
