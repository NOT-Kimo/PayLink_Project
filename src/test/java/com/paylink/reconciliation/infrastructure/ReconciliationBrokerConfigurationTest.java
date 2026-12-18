package com.paylink.reconciliation.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

/** Stage B topology for SettlementFileReady.v1 matches the shared contract. */
class ReconciliationBrokerConfigurationTest {

  private final ReconciliationBrokerConfiguration configuration =
      new ReconciliationBrokerConfiguration();

  @Test
  void declaresDurableQueueWithDeadLetterRouting() {
    Queue queue = configuration.reconciliationQueue();
    assertThat(queue.getName()).isEqualTo("paylink.reconciliation");
    assertThat(queue.isDurable()).isTrue();
    assertThat(queue.getArguments())
        .containsEntry("x-dead-letter-exchange", "")
        .containsEntry("x-dead-letter-routing-key", "paylink.reconciliation.dlq");

    Queue dlq = configuration.reconciliationDlq();
    assertThat(dlq.getName()).isEqualTo("paylink.reconciliation.dlq");
    assertThat(dlq.isDurable()).isTrue();
  }

  @Test
  void bindsQueueToSharedExchangeWithSettlementRoutingKey() {
    TopicExchange exchange = new TopicExchange("paylink.events", true, false);
    Binding binding =
        configuration.settlementFileReadyBinding(exchange, configuration.reconciliationQueue());

    assertThat(binding.getExchange()).isEqualTo("paylink.events");
    assertThat(binding.getDestination()).isEqualTo("paylink.reconciliation");
    assertThat(binding.getRoutingKey()).isEqualTo("settlement.file-ready.v1");
  }
}
