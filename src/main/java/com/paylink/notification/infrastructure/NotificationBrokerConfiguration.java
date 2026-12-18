package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.PaymentOutcomeNotifier;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.EnableRabbit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/**
 * Stage B broker topology for payment-outcome notifications: the {@code paylink.notifications}
 * queue bound to {@code payment.outcome.v1} on the shared {@code paylink.events} exchange declared
 * by the events module, plus its dead-letter queue. Registered only when {@code
 * paylink.notifications.broker-enabled=true}; the Stage A in-app listeners in {@link
 * NotificationPersistenceConfiguration} are disabled when this flag is on. Compose enables it by
 * default; tests keep the safe Stage A default.
 */
@Configuration(proxyBeanMethods = false)
@EnableRabbit
@ConditionalOnProperty(name = "paylink.notifications.broker-enabled", havingValue = "true")
class NotificationBrokerConfiguration {

  static final String EXCHANGE = "paylink.events";
  static final String NOTIFICATIONS_QUEUE = "paylink.notifications";
  static final String NOTIFICATIONS_DLQ = "paylink.notifications.dlq";
  static final String PAYMENT_OUTCOME_ROUTING_KEY = "payment.outcome.v1";

  @Bean
  Queue notificationsQueue() {
    return QueueBuilder.durable(NOTIFICATIONS_QUEUE)
        .withArgument("x-dead-letter-exchange", "")
        .withArgument("x-dead-letter-routing-key", NOTIFICATIONS_DLQ)
        .build();
  }

  @Bean
  Queue notificationsDlq() {
    return QueueBuilder.durable(NOTIFICATIONS_DLQ).build();
  }

  @Bean
  Binding paymentOutcomeBinding(TopicExchange paylinkEventsExchange, Queue notificationsQueue) {
    return BindingBuilder.bind(notificationsQueue)
        .to(paylinkEventsExchange)
        .with(PAYMENT_OUTCOME_ROUTING_KEY);
  }

  @Bean
  PaymentOutcomeBrokerListener paymentOutcomeBrokerListener(
      PaymentOutcomeNotifier notifier, ObjectMapper objectMapper) {
    return new PaymentOutcomeBrokerListener(notifier, objectMapper);
  }
}
