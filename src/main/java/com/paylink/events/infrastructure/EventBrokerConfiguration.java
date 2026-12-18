package com.paylink.events.infrastructure;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Shared durable topic exchange for Stage B events. */
@Configuration(proxyBeanMethods = false)
class EventBrokerConfiguration {

  static final String EXCHANGE = "paylink.events";

  @Bean
  TopicExchange paylinkEventsExchange() {
    return new TopicExchange(EXCHANGE, true, false);
  }
}
