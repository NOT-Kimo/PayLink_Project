package com.paylink.reconciliation.infrastructure;

import com.paylink.biller.api.CatalogPort;
import com.paylink.reconciliation.domain.SettlementStore;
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

/** Stage B RabbitMQ queue, binding and listener for SettlementFileReady.v1 events. */
@Configuration(proxyBeanMethods = false)
@EnableRabbit
@ConditionalOnProperty(name = "paylink.reconciliation.broker-enabled", havingValue = "true")
class ReconciliationBrokerConfiguration {

  static final String RECONCILIATION_QUEUE = "paylink.reconciliation";
  static final String RECONCILIATION_DLQ = "paylink.reconciliation.dlq";
  static final String SETTLEMENT_FILE_READY_ROUTING_KEY = "settlement.file-ready.v1";

  @Bean
  Queue reconciliationQueue() {
    return QueueBuilder.durable(RECONCILIATION_QUEUE)
        .withArgument("x-dead-letter-exchange", "")
        .withArgument("x-dead-letter-routing-key", RECONCILIATION_DLQ)
        .build();
  }

  @Bean
  Queue reconciliationDlq() {
    return QueueBuilder.durable(RECONCILIATION_DLQ).build();
  }

  @Bean
  Binding settlementFileReadyBinding(
      TopicExchange paylinkEventsExchange, Queue reconciliationQueue) {
    return BindingBuilder.bind(reconciliationQueue)
        .to(paylinkEventsExchange)
        .with(SETTLEMENT_FILE_READY_ROUTING_KEY);
  }

  @Bean
  SettlementFileReadyBrokerListener settlementFileReadyBrokerListener(
      SettlementStore store, CatalogPort catalog, ObjectMapper objectMapper) {
    return new SettlementFileReadyBrokerListener(store, catalog, objectMapper);
  }
}
