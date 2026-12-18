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
 * Stage B broker topology for payment-outcome notifications (Z3 prep): the durable {@code
 * paylink.events} exchange, the {@code paylink.notifications} queue bound to {@code
 * payment.outcome.v1}, and its dead-letter queue. Registered only when {@code
 * paylink.notifications.broker-enabled=true}; enable it once the V12 outbox publisher (ElSayed)
 * lands, then retire the Stage A in-app listener. The reconciliation queue/binding is declared by
 * the reconciliation module with its own consumer.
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
  TopicExchange paylinkEventsExchange() {
    return new TopicExchange(EXCHANGE, true, false);
  }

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
