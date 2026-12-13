package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.NotificationDelivery;
import com.paylink.notification.domain.NotificationScheduler;
import com.paylink.notification.domain.NotificationStore;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Temporary persistence activation while V10 remains outside Flyway's default scan until V9 lands.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "paylink.notifications.persistence-enabled", havingValue = "true")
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
}
